package com.stellarloft.gateway;

import com.alibaba.cloud.sentinel.datasource.converter.JsonConverter;
import com.alibaba.cloud.sentinel.gateway.SentinelGatewayAutoConfiguration;
import com.alibaba.cloud.sentinel.gateway.scg.SentinelSCGAutoConfiguration;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiDefinition;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiPathPredicateItem;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.GatewayApiDefinitionManager;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayFlowRule;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayRuleManager;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.MethodAwareSentinelGatewayFilter;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.server.HandlerStrategies;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.reactive.result.view.ViewResolver;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sentinel 网关限流降级响应与 Nacos 数据源规则解析测试。
 */
@SpringBootTest(
        classes = com.stellarloft.StellarGatewayApplication.class,
        properties = {
                "spring.cloud.nacos.discovery.enabled=false",
                "spring.cloud.nacos.config.enabled=false",
                "spring.cloud.sentinel.enabled=false"
        }
)
class GatewaySentinelRuleTest {

    @Autowired
    private Environment environment;

    @Autowired
    private BlockRequestHandler sentinelBlockRequestHandler;

    @Test
    void blockHandlerReturnsHttp429WithUnifiedJsonContract() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/posts"));
        ServerResponse response = sentinelBlockRequestHandler
                .handleRequest(exchange, new FlowException("stellar_public_read_api"))
                .block();
        assertThat(response).isNotNull();
        assertThat(response.statusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.headers().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);

        ServerResponse.Context writeContext = new ServerResponse.Context() {
            @Override
            public List<org.springframework.http.codec.HttpMessageWriter<?>> messageWriters() {
                return HandlerStrategies.withDefaults().messageWriters();
            }

            @Override
            public List<ViewResolver> viewResolvers() {
                return Collections.emptyList();
            }
        };
        response.writeTo(exchange, writeContext).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        String body = exchange.getResponse().getBodyAsString().block();
        assertThat(body).contains("\"code\":30002")
                .contains("\"message\":\"请求过于频繁，请稍后再试\"")
                .contains("\"data\":null");
    }

    @Test
    void writeEngagementApiGroupCoversTagFollow() throws Exception {
        // 标签关注（V52）是写操作：必须落在 stellar_write_engagement_api 组里，
        // 否则它只受公共读限流约束，刷关注无法被单独限制（设计文档 7.3 第 8 步）。
        ClassPathResource resource = new ClassPathResource("sentinel/stellar-gateway-gw-api-rules.json");
        JsonNode groups = new ObjectMapper().readTree(resource.getInputStream());
        JsonNode writeGroup = null;
        for (JsonNode group : groups) {
            if ("stellar_write_engagement_api".equals(group.path("apiName").asText())) {
                writeGroup = group;
            }
        }
        assertThat(writeGroup).as("stellar_write_engagement_api 组必须存在").isNotNull();
        List<String> patterns = new java.util.ArrayList<>();
        writeGroup.path("predicateItems").forEach(item -> patterns.add(item.path("pattern").asText()));
        assertThat(patterns).contains("/api/tags/*/follow");
        // 同组既有写接口不能被顺手删掉
        assertThat(patterns).contains("/api/posts/*/like", "/api/posts/*/favorite");
    }

    @Test
    void appealEndpointsAreCoveredByAuthAndWriteGroups() throws Exception {
        // 申诉提交是写操作 → stellar_write_engagement_api；封禁申诉入口（含进度查询）是无登录态
        // 凭证核验 → 必须额外落 stellar_auth_api，否则只有公共读限流，暴力猜密码不受限
        ClassPathResource resource = new ClassPathResource("sentinel/stellar-gateway-gw-api-rules.json");
        JsonNode groups = new ObjectMapper().readTree(resource.getInputStream());
        JsonNode authGroup = null;
        JsonNode writeGroup = null;
        for (JsonNode group : groups) {
            if ("stellar_auth_api".equals(group.path("apiName").asText())) {
                authGroup = group;
            }
            if ("stellar_write_engagement_api".equals(group.path("apiName").asText())) {
                writeGroup = group;
            }
        }
        assertThat(authGroup).as("stellar_auth_api 组必须存在").isNotNull();
        assertThat(writeGroup).as("stellar_write_engagement_api 组必须存在").isNotNull();

        List<String> authPatterns = new java.util.ArrayList<>();
        authGroup.path("predicateItems").forEach(item -> authPatterns.add(item.path("pattern").asText()));
        assertThat(authPatterns).contains("/api/appeals/ban", "/api/appeals/ban/status", "/api/auth/**");

        List<String> writePatterns = new java.util.ArrayList<>();
        writeGroup.path("predicateItems").forEach(item -> writePatterns.add(item.path("pattern").asText()));
        assertThat(writePatterns).contains("/api/appeals");
        // 既有写接口不能被顺手删掉
        assertThat(writePatterns).contains("/api/reports", "/api/posts/*/like");
    }

    @Test
    void nacosSentinelDatasourcesConfiguredForGatewayApiAndFlowRules() {
        assertThat(environment.getProperty("spring.cloud.sentinel.eager")).isEqualTo("true");

        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-api.nacos.data-id"))
                .isEqualTo("stellar-gateway-gw-api-rules");
        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-api.nacos.namespace"))
                .isEqualTo("public");
        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-api.nacos.group-id"))
                .isEqualTo("DEFAULT_GROUP");
        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-api.nacos.data-type"))
                .isEqualTo("json");
        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-api.nacos.rule-type"))
                .isEqualTo("gw-api-group");

        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-flow.nacos.data-id"))
                .isEqualTo("stellar-gateway-gw-flow-rules");
        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-flow.nacos.namespace"))
                .isEqualTo("public");
        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-flow.nacos.group-id"))
                .isEqualTo("DEFAULT_GROUP");
        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-flow.nacos.data-type"))
                .isEqualTo("json");
        assertThat(environment.getProperty("spring.cloud.sentinel.datasource.gw-flow.nacos.rule-type"))
                .isEqualTo("gw-flow");
    }

    @Test
    @SuppressWarnings("unchecked")
    void sentinelJsonConvertersDeserializeApiGroupsAndGatewayFlowRules() {
        new ReactiveWebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        SentinelGatewayAutoConfiguration.class,
                        SentinelSCGAutoConfiguration.class
                ))
                .withBean(ServerCodecConfigurer.class, ServerCodecConfigurer::create)
                .withUserConfiguration(SentinelGatewayConfig.class)
                .run(context -> {
                    assertThat(context).hasBean("sentinel-json-gw-api-group-converter");
                    assertThat(context).hasBean("sentinel-json-gw-flow-converter");
                    assertThat(context).hasBean("sentinelBlockRequestHandler");
                    assertThat(context).hasBean("sentinelGatewayFilter");
                    assertThat(context).hasBean("sentinelGatewayBlockExceptionHandler");

                    JsonConverter<ApiDefinition> apiConverter = (JsonConverter<ApiDefinition>)
                            context.getBean("sentinel-json-gw-api-group-converter");
                    JsonConverter<GatewayFlowRule> flowConverter = (JsonConverter<GatewayFlowRule>)
                            context.getBean("sentinel-json-gw-flow-converter");

                    String apiJson = """
                            [
                              {
                                "apiName": "stellar_public_read_api",
                                "predicateItems": [
                                  { "pattern": "/api/posts/**", "matchStrategy": 1 },
                                  { "pattern": "/api/posts", "matchStrategy": 0 }
                                ]
                              },
                              {
                                "apiName": "stellar_auth_api",
                                "predicateItems": [
                                  { "pattern": "/api/auth/**", "matchStrategy": 1 }
                                ]
                              }
                            ]
                            """;
                    Collection<ApiDefinition> apis = apiConverter.convert(apiJson);
                    assertThat(apis).hasSize(2);
                    ApiDefinition publicApi = apis.stream()
                            .filter(a -> "stellar_public_read_api".equals(a.getApiName()))
                            .findFirst()
                            .orElseThrow();
                    assertThat(publicApi.getPredicateItems())
                            .hasSize(2)
                            .allSatisfy(item -> assertThat(item).isInstanceOf(ApiPathPredicateItem.class));

                    String flowJson = """
                            [
                              {
                                "resource": "stellar_public_read_api",
                                "resourceMode": 1,
                                "grade": 1,
                                "count": 30,
                                "intervalSec": 1,
                                "controlBehavior": 0,
                                "burst": 0
                              }
                            ]
                            """;
                    Collection<GatewayFlowRule> flows = flowConverter.convert(flowJson);
                    assertThat(flows).hasSize(1);
                    GatewayFlowRule rule = flows.iterator().next();
                    assertThat(rule.getResource()).isEqualTo("stellar_public_read_api");
                    assertThat(rule.getResourceMode()).isEqualTo(1);
                    assertThat(rule.getCount()).isEqualTo(30.0);
                    assertThat(rule.getIntervalSec()).isEqualTo(1L);
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadsClasspathBaselineRulesWhenNacosRulesAreAbsentWithoutOverridingExistingRules() {
        new ReactiveWebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        SentinelGatewayAutoConfiguration.class,
                        SentinelSCGAutoConfiguration.class
                ))
                .withBean(ServerCodecConfigurer.class, ServerCodecConfigurer::create)
                .withUserConfiguration(SentinelGatewayConfig.class)
                .run(context -> {
                    try {
                        GatewayApiDefinitionManager.loadApiDefinitions(Collections.emptySet());
                        GatewayRuleManager.loadRules(Collections.emptySet());

                        SentinelGatewayConfig config = context.getBean(SentinelGatewayConfig.class);
                        config.loadBaselineRulesIfEmpty(context);

                        var filter = context.getBean(MethodAwareSentinelGatewayFilter.class);
                        assertThat(filter.pickMatchingApiDefinitions(MockServerWebExchange.from(
                                MockServerHttpRequest.get("/api/posts").build())))
                                .contains("stellar_public_read_api");
                        assertThat(filter.pickMatchingApiDefinitions(MockServerWebExchange.from(
                                MockServerHttpRequest.post("/api/posts").build())))
                                .doesNotContain("stellar_public_read_api");
                        assertThat(filter.pickMatchingApiDefinitions(MockServerWebExchange.from(
                                MockServerHttpRequest.delete("/api/account/sessions/42").build())))
                                .contains("stellar_account_sensitive_api");
                        assertThat(filter.pickMatchingApiDefinitions(MockServerWebExchange.from(
                                MockServerHttpRequest.get("/api/conversations/42/messages").build())))
                                .doesNotContain("stellar_write_engagement_api");
                        assertThat(filter.pickMatchingApiDefinitions(MockServerWebExchange.from(
                                MockServerHttpRequest.post("/api/conversations/42/messages").build())))
                                .contains("stellar_write_engagement_api");

                        assertThat(GatewayApiDefinitionManager.getApiDefinitions())
                                .extracting(ApiDefinition::getApiName)
                                .containsExactlyInAnyOrder(
                                        "stellar_auth_api",
                                        "stellar_upload_api",
                                        "stellar_sse_api",
                                        "stellar_account_sensitive_api",
                                        "stellar_write_engagement_api",
                                        "stellar_public_read_api");
                        assertThat(GatewayRuleManager.getRules())
                                .extracting(GatewayFlowRule::getResource)
                                .contains("stellar_auth_api", "stellar-content-route", "stellar-identity-route");

                        // 模拟 Nacos 推送覆盖：已有非空规则时，基线加载器不得覆盖
                        GatewayFlowRule nacosOverride = new GatewayFlowRule("stellar-identity-route").setCount(999);
                        GatewayRuleManager.loadRules(Collections.singleton(nacosOverride));
                        config.loadBaselineRulesIfEmpty(context);
                        assertThat(GatewayRuleManager.getRules())
                                .hasSize(1)
                                .first()
                                .extracting(GatewayFlowRule::getCount)
                                .isEqualTo(999.0);
                    } finally {
                        GatewayApiDefinitionManager.loadApiDefinitions(Collections.emptySet());
                        GatewayRuleManager.loadRules(Collections.emptySet());
                    }
                });
    }
}

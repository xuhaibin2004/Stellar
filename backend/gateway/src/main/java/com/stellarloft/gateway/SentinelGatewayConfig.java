package com.stellarloft.gateway;

import com.alibaba.cloud.sentinel.datasource.converter.JsonConverter;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiDefinition;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiPathPredicateItem;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiPredicateGroupItem;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiPredicateItem;
import com.alibaba.csp.sentinel.adapter.gateway.sc.MethodAwareSentinelGatewayFilter;
import com.alibaba.csp.sentinel.adapter.gateway.sc.MethodAwareSentinelGatewayFilter.MethodPath;
import com.alibaba.cloud.sentinel.gateway.scg.SentinelGatewayProperties;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.GatewayApiDefinitionManager;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayFlowRule;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayRuleManager;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.ServerResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 网关 Sentinel 限流 / 降级响应定制与基线规则兜底（ENV-01）：
 * <ul>
 *   <li>统一返回 HTTP 429 与 {@code {code, message, data}} JSON 契约；</li>
 *   <li>当 Nacos 尚未下发 {@code gw-api} / {@code gw-flow} 规则时，自动加载类路径基线 JSON，
 *       Nacos 后续在线推送会自动覆盖生效。</li>
 * </ul>
 */
@Slf4j
@Configuration
public class SentinelGatewayConfig {

    static final String BASELINE_API_RULES_PATH = "sentinel/stellar-gateway-gw-api-rules.json";
    static final String BASELINE_FLOW_RULES_PATH = "sentinel/stellar-gateway-gw-flow-rules.json";

    private static final ApiResponse<Void> RATE_LIMIT_BODY =
            ApiResponse.fail(ErrorCode.TOO_MANY_REQUESTS.getCode(), ErrorCode.TOO_MANY_REQUESTS.getMessage());

    @Bean
    @ConditionalOnProperty(name = {"spring.cloud.sentinel.enabled", "spring.cloud.sentinel.scg.enabled"},
            havingValue = "true", matchIfMissing = true)
    public MethodAwareSentinelGatewayFilter sentinelGatewayFilter(SentinelGatewayProperties properties) {
        return new MethodAwareSentinelGatewayFilter(properties.getOrder());
    }

    @Bean
    static BeanPostProcessor sentinelApiMethodConverter() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (!"sentinel-json-gw-api-group-converter".equals(beanName)) {
                    return bean;
                }
                ObjectMapper mapper = new ObjectMapper()
                        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
                SimpleModule module = new SimpleModule();
                module.addDeserializer(ApiPredicateItem.class, new StdDeserializer<ApiPredicateItem>(ApiPredicateItem.class) {
                    @Override
                    public ApiPredicateItem deserialize(JsonParser parser, DeserializationContext context) throws IOException {
                        JsonNode item = parser.getCodec().readTree(parser);
                        if (item.hasNonNull("pattern")) {
                            return item.hasNonNull("method") ? mapper.treeToValue(item, MethodPath.class)
                                    : mapper.treeToValue(item, ApiPathPredicateItem.class);
                        }
                        return item.has("items") ? mapper.treeToValue(item, ApiPredicateGroupItem.class) : null;
                    }
                });
                mapper.registerModule(module);
                return new JsonConverter<>(mapper, ApiDefinition.class);
            }
        };
    }

    @Bean
    public BlockRequestHandler sentinelBlockRequestHandler() {
        return (exchange, ex) -> ServerResponse
                .status(HttpStatus.TOO_MANY_REQUESTS)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(RATE_LIMIT_BODY);
    }

    @Bean
    @ConditionalOnProperty(prefix = "spring.cloud.sentinel", name = "enabled", havingValue = "true", matchIfMissing = true)
    public ApplicationListener<ApplicationReadyEvent> sentinelBaselineRuleLoader(ApplicationContext context) {
        return event -> loadBaselineRulesIfEmpty(context);
    }

    @SuppressWarnings("unchecked")
    void loadBaselineRulesIfEmpty(ApplicationContext context) {
        if (GatewayApiDefinitionManager.getApiDefinitions().isEmpty()
                && context.containsBean("sentinel-json-gw-api-group-converter")) {
            JsonConverter<ApiDefinition> apiConverter =
                    context.getBean("sentinel-json-gw-api-group-converter", JsonConverter.class);
            Collection<ApiDefinition> converted = apiConverter.convert(readClasspathJson(BASELINE_API_RULES_PATH));
            if (converted != null && !converted.isEmpty()) {
                Set<ApiDefinition> defs = new LinkedHashSet<>(converted);
                GatewayApiDefinitionManager.loadApiDefinitions(defs);
                log.info("Sentinel 未检测到 Nacos API 分组规则，已加载基线规则 {} 条", defs.size());
            }
        }
        if (GatewayRuleManager.getRules().isEmpty()
                && context.containsBean("sentinel-json-gw-flow-converter")) {
            JsonConverter<GatewayFlowRule> flowConverter =
                    context.getBean("sentinel-json-gw-flow-converter", JsonConverter.class);
            Collection<GatewayFlowRule> converted = flowConverter.convert(readClasspathJson(BASELINE_FLOW_RULES_PATH));
            if (converted != null && !converted.isEmpty()) {
                Set<GatewayFlowRule> rules = new LinkedHashSet<>(converted);
                GatewayRuleManager.loadRules(rules);
                log.info("Sentinel 未检测到 Nacos 网关流控规则，已加载基线规则 {} 条", rules.size());
            }
        }
    }

    static String readClasspathJson(String path) {
        ClassPathResource resource = new ClassPathResource(path);
        try (var in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取 Sentinel 基线规则文件失败: " + path, e);
        }
    }
}

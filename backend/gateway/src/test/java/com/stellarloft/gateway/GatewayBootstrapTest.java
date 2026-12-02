package com.stellarloft.gateway;

import com.stellarloft.StellarGatewayApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.reactive.context.ReactiveWebApplicationContext;
import org.springframework.cloud.gateway.config.GatewayProperties;
import org.springframework.cloud.gateway.config.HttpClientProperties;
import org.springframework.cloud.gateway.filter.headers.RemoveXForwardedHeadersFilter;
import org.springframework.cloud.gateway.filter.headers.XForwardedHeadersFilter;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 网关启动与模块隔离门禁测试：
 * 验证 {@code stellar-gateway} 为纯 WebFlux 响应式网关（默认端口 8080），不包含 Servlet/MVC、数据源、Flyway、Security 与 SpringDoc 依赖。
 */
@SpringBootTest(
        classes = StellarGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.cloud.nacos.discovery.enabled=false",
                "spring.cloud.nacos.config.enabled=false",
                "spring.cloud.sentinel.enabled=false"
        }
)
class GatewayBootstrapTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private Environment environment;

    @Autowired
    private GatewayProperties gatewayProperties;

    @Autowired
    private HttpClientProperties httpClientProperties;

    @Autowired
    private GatewayForwardedProperties gatewayForwardedProperties;

    @Test
    void runsAsPureReactiveGatewayWithoutServletOrPersistenceStacks() {
        assertThat(applicationContext).isInstanceOf(ReactiveWebApplicationContext.class);
        assertThat(new SpringApplication(StellarGatewayApplication.class).getWebApplicationType())
                .isEqualTo(WebApplicationType.REACTIVE);

        List<String> forbiddenClasses = List.of(
                "org.springframework.web.servlet.DispatcherServlet",
                "org.apache.catalina.startup.Tomcat",
                "org.flywaydb.core.Flyway",
                "org.springframework.security.web.SecurityFilterChain",
                "org.springdoc.core.models.GroupedOpenApi",
                "org.apache.ibatis.session.SqlSessionFactory",
                "com.mysql.cj.jdbc.Driver"
        );
        for (String className : forbiddenClasses) {
            assertThatThrownBy(() -> Class.forName(className))
                    .as("Gateway 不应引入非网关栈类: %s", className)
                    .isInstanceOf(ClassNotFoundException.class);
        }
    }

    @Test
    void exposesExpectedGatewayDefaultsInEnvironment() {
        assertThat(environment.getProperty("spring.application.name")).isEqualTo("stellar-gateway");
        assertThat(environment.getProperty("server.port")).isEqualTo("8080");
        assertThat(environment.getProperty("spring.cloud.nacos.config.import-check.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("spring.cloud.gateway.server.webflux.discovery.locator.enabled"))
                .isEqualTo("false");

        assertThat(gatewayProperties.getRoutes()).hasSize(8);
        assertThat(gatewayProperties.getRoutes()).extracting(route -> route.getId()).containsExactly(
                "stellar-mail-route",
                "stellar-content-favorites-route",
                "stellar-identity-avatar-route",
                "stellar-identity-route",
                "stellar-governance-route",
                "stellar-notification-sse-route",
                "stellar-content-route",
                "stellar-notification-route");

        assertThat(gatewayProperties.getDefaultFilters())
                .anySatisfy(filter -> {
                    assertThat(filter.getName()).isEqualTo("DedupeResponseHeader");
                    assertThat(filter.getArgs().values())
                            .anySatisfy(v -> assertThat(v).contains("Access-Control-Allow-Origin", "Vary"));
                });

        assertThat(httpClientProperties.getConnectTimeout()).isEqualTo(5000);
        assertThat(httpClientProperties.getResponseTimeout()).isEqualTo(Duration.ofSeconds(300));

        assertThat(gatewayProperties.getTrustedProxies()).isNotBlank();
        assertThat(gatewayProperties.getTrustedProxies().trim()).isNotEqualTo(".*");
        assertThat(environment.getProperty("spring.cloud.gateway.server.webflux.forwarded.enabled"))
                .isEqualTo("false");
        assertThat(environment.getProperty("spring.cloud.gateway.server.webflux.x-forwarded.for-enabled"))
                .isEqualTo("false");
        assertThat(applicationContext.getBeansOfType(RemoveXForwardedHeadersFilter.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(XForwardedHeadersFilter.class)).hasSize(1);
        assertThat(gatewayForwardedProperties.getAllowedHosts()).contains("localhost", "127.0.0.1", "[::1]");
    }
}

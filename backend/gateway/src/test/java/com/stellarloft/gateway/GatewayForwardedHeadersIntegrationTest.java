package com.stellarloft.gateway;

import com.stellarloft.StellarGatewayApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.config.GatewayProperties;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.cloud.gateway.filter.headers.RemoveXForwardedHeadersFilter;
import org.springframework.cloud.gateway.filter.headers.XForwardedHeadersFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 回归门禁：验证配置层阻止 Gateway 4.3.5 的 RemoveXForwardedHeadersFilter 注册，
 * 并确认清洗后的转发头能穿过真实的 HttpHeadersFilter 链到达下游。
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
class GatewayForwardedHeadersIntegrationTest {

    @Autowired
    private XffSanitizeGlobalFilter sanitizer;

    @Autowired
    private List<HttpHeadersFilter> headersFilters;

    @Autowired
    private GatewayProperties gatewayProperties;

    @Autowired
    private GatewayForwardedProperties forwardedProperties;

    @Test
    void builtInFiltersDoNotStripSanitizedForwardedHeaders() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://gateway.local/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("Host", "localhost:8080")
                .header("X-Forwarded-For", "1.1.1.1, 203.0.113.7")
                .header("X-Forwarded-Host", "evil.example.com")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Port", "443")
                .header("Forwarded", "for=1.1.1.1")
                .build();
        AtomicReference<ServerWebExchange> captured = new AtomicReference<>();

        sanitizer.filter(MockServerWebExchange.from(request), exchange -> {
            captured.set(exchange);
            return Mono.empty();
        }).block();

        HttpHeaders routed = HttpHeadersFilter.filterRequest(headersFilters, captured.get());

        assertThat(routed.getFirst("X-Forwarded-For")).isEqualTo("203.0.113.7");
        assertThat(routed.getFirst("X-Real-IP")).isEqualTo("203.0.113.7");
        assertThat(routed.getFirst("X-Forwarded-Host")).isEqualTo("localhost:8080");
        assertThat(routed.getFirst("X-Forwarded-Proto")).isEqualTo("https");
        assertThat(routed.getFirst("X-Forwarded-Port")).isEqualTo("443");
        assertThat(routed.containsKey("Forwarded")).isFalse();
    }

    @Test
    void removalFilterIsNotRegisteredWhileXForwardedFilterIs() {
        assertThat(headersFilters).noneMatch(RemoveXForwardedHeadersFilter.class::isInstance);
        assertThat(headersFilters).anyMatch(XForwardedHeadersFilter.class::isInstance);
    }

    @Test
    void trustedProxiesAndAllowedHostsAreConfigured() {
        assertThat(gatewayProperties.getTrustedProxies()).isNotBlank();
        assertThat(gatewayProperties.getTrustedProxies().trim()).isNotEqualTo(".*");
        assertThat(forwardedProperties.getAllowedHosts()).contains("localhost", "127.0.0.1", "[::1]");
    }
}

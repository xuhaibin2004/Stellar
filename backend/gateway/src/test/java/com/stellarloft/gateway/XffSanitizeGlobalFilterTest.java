package com.stellarloft.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.config.GatewayProperties;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XffSanitizeGlobalFilterTest {

    private static final String TRUSTED = "^(10\\..*|192\\.168\\..*|::1|0:0:0:0:0:0:0:1)$";
    private static final List<String> ALLOWED_HOSTS = List.of("stellar.example.com", "localhost", "[::1]");

    private final XffSanitizeGlobalFilter filter = filter(TRUSTED, ALLOWED_HOSTS);

    @Test
    void runsBeforeEverythingElse() {
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
    }

    @Test
    void untrustedPeerStripsSpoofedHeadersAndUsesPeerAddress() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://stellar.example.com/api/auth/login")
                .remoteAddress(new InetSocketAddress("203.0.113.9", 51234))
                .header("Host", "stellar.example.com")
                .header("X-Forwarded-For", "1.1.1.1")
                .header("X-Real-IP", "1.1.1.1")
                .header("Forwarded", "for=1.1.1.1")
                .header("X-Forwarded-Host", "evil.example.com")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Port", "443")
                .header("X-Forwarded-Prefix", "/evil")
                .build();

        HttpHeaders headers = sanitize(filter, request);

        assertThat(headers.getFirst("X-Forwarded-For")).isEqualTo("203.0.113.9");
        assertThat(headers.getFirst("X-Real-IP")).isEqualTo("203.0.113.9");
        assertThat(headers.getFirst("X-Forwarded-Host")).isEqualTo("stellar.example.com");
        assertThat(headers.getFirst("X-Forwarded-Proto")).isEqualTo("http");
        assertThat(headers.getFirst("X-Forwarded-Port")).isEqualTo("80");
        assertThat(headers.containsKey("X-Forwarded-Prefix")).isFalse();
        assertThat(headers.containsKey("Forwarded")).isFalse();
    }

    @Test
    void trustedPeerUsesRightmostUntrustedHop() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-For", "1.1.1.1, 203.0.113.7")
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-For")).isEqualTo("203.0.113.7");
    }

    @Test
    void trustedPeerSkipsTrustedProxyHops() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-For", "203.0.113.7, 10.0.0.6, 10.0.0.5")
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-For")).isEqualTo("203.0.113.7");
    }

    @Test
    void trustedPeerUsesLeftmostHopWhenAllHopsAreTrusted() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-For", "10.0.0.7, 10.0.0.6")
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-For")).isEqualTo("10.0.0.7");
    }

    @Test
    void trustedPeerFallsBackToPeerWhenForwardedHeaderHasNoValidIp() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-For", "unknown, evil.example.com")
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-For")).isEqualTo("10.0.0.5");
    }

    @Test
    void trustedPeerPreservesAllowedForwardedHost() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-Host", "stellar.example.com:443")
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-Host"))
                .isEqualTo("stellar.example.com:443");
    }

    @Test
    void trustedPeerRejectsDisallowedForwardedHostAndFallsBackToHost() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://stellar.example.com/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("Host", "stellar.example.com")
                .header("X-Forwarded-Host", "evil.example.com")
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-Host"))
                .isEqualTo("stellar.example.com");
    }

    @Test
    void hostOutsideAllowlistIsNotForwarded() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://evil.example.com/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .build();

        assertThat(sanitize(filter, request).containsKey("X-Forwarded-Host")).isFalse();
    }

    @Test
    void wildcardAllowlistMatchesSubdomainOnly() {
        XffSanitizeGlobalFilter wildcard = filter(TRUSTED, List.of("*.example.com"));
        MockServerHttpRequest allowed = MockServerHttpRequest.get("http://api.example.com/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("Host", "api.example.com")
                .build();
        MockServerHttpRequest apex = MockServerHttpRequest.get("http://example.com/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("Host", "example.com")
                .build();

        assertThat(sanitize(wildcard, allowed).getFirst("X-Forwarded-Host"))
                .isEqualTo("api.example.com");
        assertThat(sanitize(wildcard, apex).containsKey("X-Forwarded-Host")).isFalse();
    }

    @Test
    void trustedPeerPreservesValidProtoAndPort() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Port", "8443")
                .build();

        HttpHeaders headers = sanitize(filter, request);

        assertThat(headers.getFirst("X-Forwarded-Proto")).isEqualTo("https");
        assertThat(headers.getFirst("X-Forwarded-Port")).isEqualTo("8443");
    }

    @Test
    void invalidProtoAndPortFallBackToRequestAndHostPort() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("Host", "localhost:8080")
                .header("X-Forwarded-Proto", "ftp")
                .header("X-Forwarded-Port", "99999")
                .build();

        HttpHeaders headers = sanitize(filter, request);

        assertThat(headers.getFirst("X-Forwarded-Proto")).isEqualTo("http");
        assertThat(headers.getFirst("X-Forwarded-Port")).isEqualTo("8080");
    }

    @Test
    void normalizesIpv6Client() {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-For", "2001:db8::1")
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-For"))
                .isEqualTo("2001:db8:0:0:0:0:0:1");
    }

    @Test
    void normalizesIpv4MappedPeerBeforeTrustCheck() throws UnknownHostException {
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress(InetAddress.getByName("::ffff:10.0.0.5"), 51234))
                .header("X-Forwarded-For", "203.0.113.7")
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-For")).isEqualTo("203.0.113.7");
    }

    @Test
    void writesUnknownWhenRemoteAddressIsMissing() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/auth/login")
                .header("X-Forwarded-For", "1.1.1.1")
                .build();

        HttpHeaders headers = sanitize(filter, request);

        assertThat(headers.getFirst("X-Forwarded-For")).isEqualTo("unknown");
        assertThat(headers.containsKey("X-Real-IP")).isFalse();
    }

    @Test
    void rejectsMissingOrTrustAllProxyConfiguration() {
        assertThatThrownBy(() -> filter(" ", ALLOWED_HOSTS))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> filter(".*", ALLOWED_HOSTS))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> filter("^.*$", ALLOWED_HOSTS))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void untrustedHopInsideTheLastTwentyWins() {
        // 右起 10 个可信代理，再往左是真实客户端，再往左是不可信伪造段
        List<String> hops = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            hops.add("10.0.0.1");
        }
        hops.add("203.0.113.7");
        for (int i = 0; i < 10; i++) {
            hops.add("10.0.0.1");
        }
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-For", String.join(", ", hops))
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-For")).isEqualTo("203.0.113.7");
    }

    @Test
    void overlongForwardedChainIsBoundedToTheRightmostTwentyHops() {
        // 101 跳：最左是伪造值，右侧 100 跳全是可信代理。
        // 反向扫描只看最后 20 跳就短路，伪造值不可能被采纳（与原「窗口最左」语义一致）。
        List<String> hops = new ArrayList<>();
        hops.add("203.0.113.99");
        for (int i = 0; i < 100; i++) {
            hops.add("10.0.0.1");
        }
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-For", String.join(", ", hops))
                .build();

        String clientIp = sanitize(filter, request).getFirst("X-Forwarded-For");

        assertThat(clientIp).isEqualTo("10.0.0.1");
        assertThat(clientIp).isNotEqualTo("203.0.113.99");
    }

    @Test
    void hugeForwardedHeaderWithNoValidIpFallsBackToPeerWithoutUnboundedWork() {
        // 5000 个非法段：总扫描段数达到硬上限后立即返回对端地址，不做全量归一化
        StringBuilder header = new StringBuilder("x");
        for (int i = 0; i < 5000; i++) {
            header.append(",x");
        }
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-For", header.toString())
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-For")).isEqualTo("10.0.0.5");
    }

    @Test
    void multipleForwardedForHeadersAreScannedFromTheLastOne() {
        // 多值 header 等价于「用逗号拼接」：最后一条 header 的最右段才是最近的代理
        MockServerHttpRequest request = MockServerHttpRequest.get("http://localhost:8080/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 51234))
                .header("X-Forwarded-For", "203.0.113.7")
                .header("X-Forwarded-For", "10.0.0.6")
                .build();

        assertThat(sanitize(filter, request).getFirst("X-Forwarded-For")).isEqualTo("203.0.113.7");
    }

    private static XffSanitizeGlobalFilter filter(String trustedProxies, List<String> allowedHosts) {
        GatewayProperties gatewayProperties = new GatewayProperties();
        gatewayProperties.setTrustedProxies(trustedProxies);
        GatewayForwardedProperties forwardedProperties = new GatewayForwardedProperties();
        forwardedProperties.setAllowedHosts(allowedHosts);
        return new XffSanitizeGlobalFilter(gatewayProperties, forwardedProperties);
    }

    private static HttpHeaders sanitize(XffSanitizeGlobalFilter filter, MockServerHttpRequest request) {
        List<ServerWebExchange> captured = new ArrayList<>();
        filter.filter(MockServerWebExchange.from(request), exchange -> {
            captured.add(exchange);
            return Mono.empty();
        }).block();
        return captured.get(0).getRequest().getHeaders();
    }
}

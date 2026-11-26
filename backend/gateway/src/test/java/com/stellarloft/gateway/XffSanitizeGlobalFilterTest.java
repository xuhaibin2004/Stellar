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

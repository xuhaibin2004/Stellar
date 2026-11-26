package com.stellarloft.gateway;

import com.stellarloft.StellarGatewayApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.DedupeResponseHeaderGatewayFilterFactory;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 网关路由矩阵与 CORS 响应头去重过滤器的参数化测试。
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
class GatewayCorsDedupeAndPathMatrixTest {

    @Autowired
    private RouteLocator routeLocator;

    @Autowired
    private DedupeResponseHeaderGatewayFilterFactory dedupeFilterFactory;

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/emails",
            "/api/emails/preferences",
            "/api/emails/test",
            "/api/emails/suppressions",
            "/api/emails/unsubscribe",
            "/api/emails/unsubscribe/preview",
            "/api/admin/suppressions",
            "/api/admin/suppressions/summary",
            "/api/admin/suppressions/42"
    })
    void routesAllMailEndpointsToStellarMailRoute(String path) {
        assertThat(firstMatchingRouteId(path)).isEqualTo("stellar-mail-route");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/auth/login",
            "/api/auth/register",
            "/api/auth/refresh",
            "/api/auth/forgot-password",
            "/api/auth/reset-password",
            "/api/auth/oauth/providers",
            "/api/auth/oauth/github/authorize",
            "/api/auth/oauth/github/callback",
            "/api/users/me",
            "/api/users/me/blocked",
            "/api/account/security",
            "/api/account/2fa/setup",
            "/api/account/oauth/bindings",
            "/api/account/oauth/github/authorize",
            "/api/account/oauth/github/bind",
            "/api/account/oauth/github",
            "/api/account/password/set",
            "/api/badges",
            "/api/leaderboard",
            "/api/admin/users/42/security",
            "/api/admin/users/42/security/2fa/reset",
            "/api/admin/users/42/security/force-logout"
    })
    void routesIdentityEndpointsToStellarIdentityRoute(String path) {
        assertThat(firstMatchingRouteId(path)).isEqualTo("stellar-identity-route");
    }

    @Test
    void routesAvatarUploadsToStellarIdentityAvatarRoute() {
        assertThat(firstMatchingRouteId("/uploads/avatars/42.png"))
                .isEqualTo("stellar-identity-avatar-route");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/announcements",
            "/api/announcements/42",
            "/api/reports",
            "/api/admin/reports",
            "/api/admin/reviews",
            "/api/admin/users",
            "/api/admin/users/42",
            "/api/admin/statistics/overview",
            "/api/admin/messages",
            "/api/admin/logs",
            "/api/admin/announcements",
            "/api/admin/posts/1/pin",
            "/api/admin/questions/1/lock",
            "/api/admin/answers/1/hide",
            "/api/admin/comments/1",
            "/api/admin/answer-comments/1",
            "/api/admin/question-comments/1"
    })
    void routesGovernanceEndpointsToStellarGovernanceRoute(String path) {
        assertThat(firstMatchingRouteId(path)).isEqualTo("stellar-governance-route");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/posts",
            "/api/posts/101",
            "/api/posts/101/related",
            "/api/questions",
            "/api/questions/202",
            "/api/questions/202/answers",
            "/api/answers/1",
            "/api/answers/1/upvote",
            "/api/comments",
            "/api/comments/1/upvote",
            "/api/answer-comments/9/replies",
            "/api/question-comments/9/replies",
            "/api/boards",
            "/api/boards/general",
            "/api/tags",
            "/api/tags/1",
            "/api/search/posts",
            "/api/recommendations/posts",
            "/api/uploads/images",
            "/uploads/2026/11/avatar.png",
            "/uploads/posts/2026/11/avatar.png",
            "/api/admin/content/posts",
            "/api/admin/content/questions",
            "/api/admin/boards",
            "/api/admin/tags",
            "/api/admin/tags/merge"
    })
    void routesContentEndpointsToStellarContentRoute(String path) {
        assertThat(firstMatchingRouteId(path)).isEqualTo("stellar-content-route");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/notifications",
            "/api/notifications/stream",
            "/api/notifications/preferences",
            "/api/messages",
            "/api/messages/42",
            "/api/conversations",
            "/api/conversations/42"
    })
    void routesNotificationEndpointsToStellarNotificationRoute(String path) {
        assertThat(firstMatchingRouteId(path)).isEqualTo("stellar-notification-route");
    }

    @Test
    void contentFavoritesWinsOverIdentityUserPrefix() {
        assertThat(firstMatchingRouteId("/api/users/me/favorites"))
                .isEqualTo("stellar-content-favorites-route");
    }

    @Test
    void identityAdminSecurityWinsOverGovernanceAdminUsersPrefix() {
        assertThat(firstMatchingRouteId("/api/admin/users/42/security"))
                .isEqualTo("stellar-identity-route");
        assertThat(firstMatchingRouteId("/api/admin/users/42/security/2fa/reset"))
                .isEqualTo("stellar-identity-route");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/internal",
            "/internal/mails",
            "/internal/mails/send-token",
            "/internal/mails/send-notice",
            "/internal/mails/trigger",
            "/internal/mails/trigger-digest",
            "/internal/mails/clear-suppression",
            "/v3/api-docs",
            "/v3/api-docs/swagger-config",
            "/swagger-ui/index.html",
            "/actuator/health",
            "/api/unknown",
            "/",
            "/robots.txt"
    })
    void leavesInternalAndDocPathsUnmatchedByPublicRoutes(String path) {
        assertThat(firstMatchingRouteId(path)).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "http://localhost:5173, true",
            "http://127.0.0.1:5173, true"
    })
    void dedupeFilterCollapsesDuplicateCorsHeadersToSingleUniqueValue(String origin, String credentials) {
        DedupeResponseHeaderGatewayFilterFactory.Config config =
                new DedupeResponseHeaderGatewayFilterFactory.Config();
        config.setName("Access-Control-Allow-Origin Access-Control-Allow-Credentials Vary");
        config.setStrategy(DedupeResponseHeaderGatewayFilterFactory.Strategy.RETAIN_UNIQUE);

        GatewayFilter filter = dedupeFilterFactory.apply(config);
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/posts"));
        HttpHeaders responseHeaders = exchange.getResponse().getHeaders();
        responseHeaders.add(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
        responseHeaders.add(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
        responseHeaders.add(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, credentials);
        responseHeaders.add(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, credentials);
        responseHeaders.add(HttpHeaders.VARY, HttpHeaders.ORIGIN);
        responseHeaders.add(HttpHeaders.VARY, HttpHeaders.ORIGIN);

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(responseHeaders.get(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).containsExactly(origin);
        assertThat(responseHeaders.get(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).containsExactly(credentials);
        assertThat(responseHeaders.get(HttpHeaders.VARY)).containsExactly(HttpHeaders.ORIGIN);
    }

    private String firstMatchingRouteId(String path) {
        List<Route> ordered = routeLocator.getRoutes()
                .collectList()
                .block()
                .stream()
                .sorted(Comparator.comparingInt(Route::getOrder))
                .toList();
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
        for (Route route : ordered) {
            Boolean matched = Mono.from(route.getPredicate().apply(exchange)).block();
            if (Boolean.TRUE.equals(matched)) {
                return route.getId();
            }
        }
        return null;
    }
}

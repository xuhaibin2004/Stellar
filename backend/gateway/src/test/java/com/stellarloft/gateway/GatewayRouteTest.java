package com.stellarloft.gateway;

import com.stellarloft.StellarGatewayApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.config.GlobalCorsProperties;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.cors.CorsConfiguration;
import reactor.core.publisher.Mono;

import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 网关路由优先级、内部路径屏蔽与 CORS 配置测试。
 */
@SpringBootTest(
        classes = StellarGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.cloud.nacos.discovery.enabled=false",
                "spring.cloud.nacos.config.enabled=false",
                "spring.cloud.sentinel.enabled=false"
        }
)
@AutoConfigureWebTestClient
class GatewayRouteTest {

    @Autowired
    private RouteLocator routeLocator;

    @Autowired
    private GlobalCorsProperties globalCorsProperties;

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void routesFiveServicesWithExpectedOrderAndUris() {
        List<Route> routes = routeLocator.getRoutes()
                .collectList()
                .block();
        assertThat(routes).isNotNull();

        List<Route> ordered = routes.stream()
                .sorted(Comparator.comparingInt(Route::getOrder))
                .toList();
        assertThat(ordered).extracting(Route::getId).containsExactly(
                "stellar-mail-route",
                "stellar-content-favorites-route",
                "stellar-identity-avatar-route",
                "stellar-identity-route",
                "stellar-governance-route",
                "stellar-notification-sse-route",
                "stellar-content-route",
                "stellar-notification-route");

        assertThat(ordered).extracting(route -> route.getUri().toString()).containsExactly(
                "lb://stellar-mail",
                "lb://stellar-content",
                "lb://stellar-identity",
                "lb://stellar-identity",
                "lb://stellar-governance",
                "lb://stellar-notification",
                "lb://stellar-content",
                "lb://stellar-notification");

        assertThat(ordered).extracting(Route::getOrder).containsExactly(0, 1, 2, 3, 4, 5, 6, 7);
        Route sseRoute = ordered.stream().filter(route -> route.getId().equals("stellar-notification-sse-route"))
                .findFirst().orElseThrow();
        assertThat(sseRoute.getMetadata()).containsEntry("response-timeout", -1);

        assertThat(resolveFirstMatchingRouteId(ordered, "/api/emails")).isEqualTo("stellar-mail-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/emails/preferences")).isEqualTo("stellar-mail-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/emails/unsubscribe/preview")).isEqualTo("stellar-mail-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/suppressions")).isEqualTo("stellar-mail-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/suppressions/42")).isEqualTo("stellar-mail-route");

        assertThat(resolveFirstMatchingRouteId(ordered, "/api/auth/login")).isEqualTo("stellar-identity-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/users/me")).isEqualTo("stellar-identity-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/account/security")).isEqualTo("stellar-identity-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/badges")).isEqualTo("stellar-identity-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/leaderboard")).isEqualTo("stellar-identity-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/uploads/avatars/42.png"))
                .isEqualTo("stellar-identity-avatar-route");

        assertThat(resolveFirstMatchingRouteId(ordered, "/api/announcements")).isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/reports")).isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/reports")).isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/users")).isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/users/42")).isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/statistics/overview")).isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/posts/1/pin")).isEqualTo("stellar-governance-route");
        // 申诉系统：用户入口与后台入口都归治理服务，且不能抢 content 的 /api/admin/content/**
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/appeals")).isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/appeals/ban")).isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/appeals/ban/status"))
                .isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/appeals/mine")).isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/appeals/42/withdraw"))
                .isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/appeals"))
                .isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/appeals/counts"))
                .isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/appeals/42/resolve"))
                .isEqualTo("stellar-governance-route");

        assertThat(resolveFirstMatchingRouteId(ordered, "/api/posts")).isEqualTo("stellar-content-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/posts/101/related")).isEqualTo("stellar-content-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/questions/202/answers")).isEqualTo("stellar-content-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/answer-comments/9/replies")).isEqualTo("stellar-content-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/uploads/images")).isEqualTo("stellar-content-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/uploads/2026/avatar.png")).isEqualTo("stellar-content-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/uploads/posts/2026/11/a.png"))
                .isEqualTo("stellar-content-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/content/posts")).isEqualTo("stellar-content-route");

        assertThat(resolveFirstMatchingRouteId(ordered, "/api/notifications")).isEqualTo("stellar-notification-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/notifications/stream"))
                .isEqualTo("stellar-notification-sse-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/messages")).isEqualTo("stellar-notification-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/conversations")).isEqualTo("stellar-notification-route");
    }

    @Test
    void resolvesContentAndIdentityAdminPathConflictsByExplicitOrder() {
        List<Route> ordered = orderedRoutes();

        assertThat(resolveFirstMatchingRouteId(ordered, "/api/users/me/favorites"))
                .isEqualTo("stellar-content-favorites-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/users/42/security"))
                .isEqualTo("stellar-identity-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/users/42/security/2fa/reset"))
                .isEqualTo("stellar-identity-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/users"))
                .isEqualTo("stellar-governance-route");
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/admin/users/42/ban"))
                .isEqualTo("stellar-governance-route");
    }

    @Test
    void leavesUnknownInternalAndDocPathsUnmatched() {
        List<Route> ordered = orderedRoutes();

        assertThat(resolveFirstMatchingRouteId(ordered, "/internal/mails/send-token")).isNull();
        assertThat(resolveFirstMatchingRouteId(ordered, "/internal/mails/trigger")).isNull();
        assertThat(resolveFirstMatchingRouteId(ordered, "/v3/api-docs")).isNull();
        assertThat(resolveFirstMatchingRouteId(ordered, "/swagger-ui/index.html")).isNull();
        assertThat(resolveFirstMatchingRouteId(ordered, "/actuator/health")).isNull();
        assertThat(resolveFirstMatchingRouteId(ordered, "/api/unknown")).isNull();
        assertThat(resolveFirstMatchingRouteId(ordered, "/")).isNull();
    }

    @Test
    void internalPathsReturn404ThroughGateway() {
        webTestClient.get()
                .uri("/internal/mails/send-token")
                .header("X-Request-Id", "bad id")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().valueMatches("X-Request-Id", "[0-9a-f-]{36}")
                .expectBody().jsonPath("$.code").isEqualTo(20004);
    }

    @Test
    void missingServiceReturnsUnified503WithRequestId() {
        webTestClient.get().uri("/api/posts")
                .header("X-Request-Id", "request_503")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().valueEquals("X-Request-Id", "request_503")
                .expectBody().jsonPath("$.code").isEqualTo(50000);
    }

    @Test
    void globalCorsAllowsViteOriginsWithCredentials() {
        CorsConfiguration cors = globalCorsProperties.getCorsConfigurations().get("/**");
        assertThat(cors).isNotNull();
        assertThat(cors.getAllowedOriginPatterns()).contains("http://localhost:5173", "http://127.0.0.1:5173");
        assertThat(cors.getAllowedMethods()).contains("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
        assertThat(cors.getAllowCredentials()).isTrue();
    }

    private List<Route> orderedRoutes() {
        return routeLocator.getRoutes()
                .collectList()
                .block()
                .stream()
                .sorted(Comparator.comparingInt(Route::getOrder))
                .toList();
    }

    private static String resolveFirstMatchingRouteId(List<Route> orderedRoutes, String path) {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
        for (Route route : orderedRoutes) {
            Boolean matched = Mono.from(route.getPredicate().apply(exchange)).block();
            if (Boolean.TRUE.equals(matched)) {
                return route.getId();
            }
        }
        return null;
    }
}

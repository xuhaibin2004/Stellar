package com.stellarloft.common.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * 业务服务的 CORS 配置：与网关 {@code globalcors} 保持同一口径。
 *
 * <ul>
 *   <li>来源：{@code allowedOriginPatterns}（与网关一致），支持逗号分隔多来源，空白项会被过滤；
 *       不能退回 {@code allowedOrigins}，因为后者无法与 {@code allowCredentials(true)} 共存通配。</li>
 *   <li>方法：补齐 {@code PATCH}，与网关 allowedMethods 完全一致。</li>
 *   <li>凭证：{@code allowCredentials(true)}，与网关及前端「携带 Cookie / Authorization」的口径一致，
 *       前提是来源为精确域名而非 {@code *}。</li>
 *   <li>请求头：网关放开 {@code *} 并原样转发，服务侧只钉住前端实际需要的白名单
 *       （含 {@code X-Request-Id} 全链路透传）；响应头把 {@code X-Request-Id} 暴露给浏览器。</li>
 * </ul>
 *
 * <p>生产环境走同域 Nginx，不放开 {@code *}；来源由 {@code STELLAR_CORS_ALLOWED_ORIGINS} 注入。
 */
@Configuration
public class CorsConfig {

    /** 与网关 globalcors.allowedMethods 对齐（PATCH 用于局部更新） */
    private static final List<String> ALLOWED_METHODS =
            List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");

    /**
     * 前端实际会用到的请求头：Authorization / Content-Type / X-Device-Id（当前设备标记）/
     * X-Request-Id（链路追踪）。网关侧放开 {@code *}，这里是它的最小子集。
     */
    private static final List<String> ALLOWED_HEADERS =
            List.of("Authorization", "Content-Type", "X-Device-Id", "X-Request-Id");

    /** 让浏览器能读到链路 ID，便于前端报错时带上 requestId */
    private static final List<String> EXPOSED_HEADERS = List.of("X-Request-Id");

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${stellar.cors.allowed-origins}") List<String> allowedOrigins) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(normalize(allowedOrigins));
        config.setAllowedMethods(ALLOWED_METHODS);
        config.setAllowedHeaders(ALLOWED_HEADERS);
        config.setExposedHeaders(EXPOSED_HEADERS);
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        // 对 /api 与 /uploads 全部生效
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /** 过滤空串 / 空白项并 trim：环境变量里多写的逗号不应变成空来源 */
    private static List<String> normalize(List<String> origins) {
        if (origins == null) {
            return List.of();
        }
        return origins.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .toList();
    }
}

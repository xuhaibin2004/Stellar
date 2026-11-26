package com.stellarloft.common.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * CORS 配置：仅放行前端开发服务器来源，允许 Authorization 头。
 * 生产环境走同域 Nginx，不放开 *。
 */
@Configuration
public class CorsConfig {

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${stellar.cors.allowed-origins}") List<String> allowedOrigins) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(allowedOrigins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        // 两步验证轮次：X-Device-Id 只用于「当前设备」标记与「下线其他设备」，不是认证凭证
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Device-Id"));
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        // 对 /api 与 /uploads 全部生效
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}

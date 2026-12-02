package com.stellarloft.common.config;

import org.junit.jupiter.api.Test;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link CorsConfig} 与网关 globalcors 的口径一致性测试。
 */
class CorsConfigTest {

    private CorsConfiguration configurationFor(List<String> origins) {
        CorsConfigurationSource source = new CorsConfig().corsConfigurationSource(origins);
        return ((UrlBasedCorsConfigurationSource) source).getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest());
    }

    @Test
    void bindsAllowedOriginPatternsInsteadOfExactOrigins() {
        CorsConfiguration config = configurationFor(List.of("http://localhost:5173", "http://127.0.0.1:5173"));

        assertThat(config.getAllowedOriginPatterns())
                .containsExactly("http://localhost:5173", "http://127.0.0.1:5173");
        // allowedOrigins 与 allowedOriginPatterns 互斥，前者必须为空
        assertThat(config.getAllowedOrigins()).isNull();
    }

    @Test
    void allowsPatchLikeGateway() {
        CorsConfiguration config = configurationFor(List.of("http://localhost:5173"));

        assertThat(config.getAllowedMethods())
                .containsExactly("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    }

    @Test
    void allowsCredentialsForAuthorizationHeader() {
        CorsConfiguration config = configurationFor(List.of("http://localhost:5173"));

        assertThat(config.getAllowCredentials()).isTrue();
        assertThat(config.getAllowedHeaders()).contains("Authorization", "Content-Type", "X-Device-Id");
    }

    @Test
    void exposesRequestIdToBrowser() {
        CorsConfiguration config = configurationFor(List.of("http://localhost:5173"));

        assertThat(config.getExposedHeaders()).contains("X-Request-Id");
    }

    @Test
    void filtersBlankOriginsFromEnvironmentVariable() {
        CorsConfiguration config = configurationFor(
                List.of("http://localhost:5173", " ", "", "  http://127.0.0.1:5173  "));

        assertThat(config.getAllowedOriginPatterns())
                .containsExactly("http://localhost:5173", "http://127.0.0.1:5173");
    }

    @Test
    void toleratesNullOriginList() {
        CorsConfiguration config = configurationFor(null);

        assertThat(config.getAllowedOriginPatterns()).isEmpty();
    }
}

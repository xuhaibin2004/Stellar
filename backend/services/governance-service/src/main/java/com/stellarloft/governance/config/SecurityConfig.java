package com.stellarloft.governance.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.security.InternalTokenFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;
import com.stellarloft.security.JwtAuthenticationFilter;
import com.stellarloft.security.RestAccessDeniedHandler;
import com.stellarloft.security.RestAuthenticationEntryPoint;

/**
 * 治理与运营统计服务安全过滤链（端口 8093）。
 *
 * <p>服务间内部端点 {@code /internal/**} 由 {@link InternalTokenFilter} 按 {@code X-Internal-Token}
 * 独立鉴权（permitAll 避免再走用户 JWT），网关亦不向外暴露 {@code /internal/**}。
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final RestAuthenticationEntryPoint authenticationEntryPoint;
    private final RestAccessDeniedHandler accessDeniedHandler;
    private final CorsConfigurationSource corsConfigurationSource;
    private final ObjectMapper objectMapper;

    @Value("${stellar.internal.token:}")
    private String internalToken;

    /** 与 {@code springdoc.api-docs.enabled} 同口径：cloud 关闭 OpenAPI 后安全链同步收口 */
    @Value("${springdoc.api-docs.enabled:true}")
    private boolean apiDocsEnabled;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        InternalTokenFilter internalTokenFilter = new InternalTokenFilter(() -> internalToken, objectMapper);
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/internal/**").permitAll()
                        // 公告强制弹窗拉取与已读/确认必须登录（必须排在公告 permitAll 之前，防游客绕过）
                        .requestMatchers(HttpMethod.GET, "/api/announcements/pending-popups").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/announcements/*/read",
                                "/api/announcements/*/acknowledge").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/announcements", "/api/announcements/**").permitAll()
                        .requestMatchers("/api/admin/**").hasAnyRole("MODERATOR", "ADMIN")
                        // 申诉：封禁申诉入口与进度查询必须匿名可达（被封禁用户拿不到 JWT）。
                        // 顺序敏感：必须排在下面 /api/appeals/** 的 authenticated() 之前，
                        // 否则会被后者先匹配成 401。
                        .requestMatchers(HttpMethod.POST, "/api/appeals/ban",
                                "/api/appeals/ban/status").permitAll()
                        .requestMatchers("/api/appeals/**").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/reports").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/reports/mine").authenticated()
                        .requestMatchers("/favicon.ico", "/error").permitAll();
                    // 文档端点与 springdoc 开关同口径：cloud 关闭 api-docs 后不再放行
                    if (apiDocsEnabled) {
                        auth.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .exceptionHandling(eh -> eh
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(internalTokenFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public FilterRegistrationBean<JwtAuthenticationFilter> jwtFilterRegistration(JwtAuthenticationFilter filter) {
        FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}

package com.stellarloft.identity.config;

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
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;
import com.stellarloft.security.JwtAuthenticationFilter;
import com.stellarloft.security.RestAccessDeniedHandler;
import com.stellarloft.security.RestAuthenticationEntryPoint;

/**
 * 身份与账号服务安全过滤链（端口 8094）。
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
    private final CoreInternalProperties internalProperties;
    private final ObjectMapper objectMapper;

    /**
     * 与 {@code springdoc.api-docs.enabled} 同口径：cloud / 生产关闭 OpenAPI 后，
     * 安全链不再放行文档端点，形成「配置关闭 + 链路拒绝」双保险。
     */
    @Value("${springdoc.api-docs.enabled:true}")
    private boolean apiDocsEnabled;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        InternalTokenFilter internalTokenFilter =
                new InternalTokenFilter(internalProperties::getToken, objectMapper);
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                            // 服务间内部接口：没有终端用户 JWT，由 X-Internal-Token 过滤器单独把关
                            .requestMatchers("/internal/**").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/register/email-code",
                                    "/api/auth/login", "/api/auth/refresh",
                                    "/api/auth/2fa/verify",
                                    "/api/auth/2fa/enroll/setup", "/api/auth/2fa/enroll/enable",
                                    "/api/auth/oauth/github/callback").permitAll()
                            .requestMatchers(HttpMethod.GET,
                                    "/api/auth/oauth/providers",
                                    "/api/auth/oauth/github/authorize").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/account/email/confirm").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/account/email/confirm").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/account/password/forgot").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/account/password/reset").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/account/password/reset").permitAll()
                            // 注销公开流程（仅 V1：GET/POST /api/account/deletion/confirm 有对应控制器）
                            .requestMatchers(HttpMethod.GET, "/api/account/deletion/confirm").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/account/deletion/confirm").permitAll()
                            .requestMatchers("/api/account/**").authenticated()
                            // 治理域：后台整体要求版主/管理员；方法级 @PreAuthorize 再做一层（日志仅 ADMIN）
                            .requestMatchers("/api/admin/**").hasAnyRole("MODERATOR", "ADMIN")
                            // 公开用户与榜单查询
                            .requestMatchers(HttpMethod.GET, "/api/users/me").authenticated()
                            .requestMatchers(HttpMethod.GET, "/api/users/me/blocks").authenticated()
                            .requestMatchers(HttpMethod.GET, "/api/users/*/followers", "/api/users/*/following").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/users/*/reputation").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/users/by-username/*").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/users/*").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/badges", "/api/badges/**").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/leaderboard").permitAll()
                            // 头像静态资源由 identity 提供；只放行 avatars。
                            // content 的帖子配图由 content-service 独立放行 GET/HEAD（见其 SecurityConfig 与 README）
                            .requestMatchers(HttpMethod.GET, "/uploads/avatars/**").permitAll()
                            .requestMatchers(HttpMethod.HEAD, "/uploads/avatars/**").permitAll()
                            .requestMatchers("/favicon.ico", "/error").permitAll();
                    // 文档端点与 springdoc 开关同口径：cloud 关闭 api-docs 后，这里也不再放行（走认证/拒绝）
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
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    @Bean
    public FilterRegistrationBean<JwtAuthenticationFilter> jwtFilterRegistration(JwtAuthenticationFilter filter) {
        FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}

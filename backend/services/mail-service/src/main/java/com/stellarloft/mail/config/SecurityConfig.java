package com.stellarloft.mail.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.security.InternalTokenFilter;
import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import com.stellarloft.security.JwtAuthenticationFilter;
import com.stellarloft.security.RestAccessDeniedHandler;
import com.stellarloft.security.RestAuthenticationEntryPoint;

/**
 * 邮件服务安全配置：
 * - /internal/** 由 {@link InternalTokenFilter} 按 {@code X-Internal-Token} 拦截（permitAll 避免再被 JWT 拦截）；
 * - 公开退订 / 一键退订放行在 {@code /api/emails/**} 之前；
 * - 管理端 {@code /api/admin/**} 维持 MODERATOR/ADMIN URL 闸 + Controller 方法级 ADMIN 双闸。
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final RestAuthenticationEntryPoint authenticationEntryPoint;
    private final RestAccessDeniedHandler accessDeniedHandler;
    private final MailInternalProperties internalProperties;
    private final ObjectMapper objectMapper;

    /** 与 {@code springdoc.api-docs.enabled} 同口径：cloud 关闭 OpenAPI 后安全链同步收口 */
    @Value("${springdoc.api-docs.enabled:true}")
    private boolean apiDocsEnabled;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        InternalTokenFilter internalTokenFilter =
                new InternalTokenFilter(internalProperties::getToken, objectMapper);
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> {
                    auth
                            // 容器把异常转发到 /error 时是 ERROR 分发，STATELESS 不保留 SecurityContext，
                            // 不放行会把内部错误页二次改写成 401（与 notification / governance 口径一致）
                            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                            .requestMatchers("/internal/**").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/emails/unsubscribe").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/emails/unsubscribe").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/emails/one-click-unsubscribe").permitAll()
                            .requestMatchers("/api/emails/**").authenticated()
                            .requestMatchers("/api/admin/**").hasAnyRole("MODERATOR", "ADMIN")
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

    /** 关闭 JwtAuthenticationFilter 的 Servlet 容器级自动注册，避免过滤链重复执行。 */
    @Bean
    public FilterRegistrationBean<JwtAuthenticationFilter> jwtFilterRegistration(JwtAuthenticationFilter filter) {
        FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}

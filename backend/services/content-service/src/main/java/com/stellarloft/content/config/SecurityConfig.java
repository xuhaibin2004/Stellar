package com.stellarloft.content.config;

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
 * content-service 安全过滤链（无状态 JWT）。
 *
 * <p>放行清单只覆盖 content 实际提供的接口：
 * GET /api/posts/**、/api/boards/**、/api/tags/**、/api/questions/**、/api/answers/**、
 * /api/comments/**、/api/answer-comments/**、/api/question-comments/**、/api/search/** 公开；
 * GET /api/posts/mine、/api/questions/mine、/api/users/me/favorites、/api/tags/following 与推荐流需登录；
 * /api/admin/** 仅 MODERATOR / ADMIN；
 * {@code /internal/**} 由 {@link InternalTokenFilter} 按 {@code X-Internal-Token} 独立把关。
 * 其余请求一律认证。响应头保持 Spring Security 默认（含 X-Content-Type-Options: nosniff、frameOptions deny）。
 */
@Configuration
@EnableWebSecurity
// 治理域：开启方法级鉴权，后台 Controller 用 @PreAuthorize 做 URL 规则之外的第二道防线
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
                        // 服务间内部接口：没有终端用户 JWT，由 InternalTokenFilter 校验 X-Internal-Token
                        .requestMatchers("/internal/**").permitAll()
                        // 健康检查（仅 health；metrics 走 JMX）
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        // 内容域：/mine 需登录，且必须声明在 /api/posts/** 通配之前（首个匹配的规则生效）
                        .requestMatchers(HttpMethod.GET, "/api/posts/mine").authenticated()
                        // 问答域：/mine 需登录；问题与回答的 GET 放行（POST/PUT/DELETE 走 anyRequest().authenticated()）
                        .requestMatchers(HttpMethod.GET, "/api/questions/mine").authenticated()
                        // 互动域：我的收藏需登录
                        .requestMatchers(HttpMethod.GET, "/api/users/me/favorites").authenticated()
                        // 标签关注轮次（V52）：我关注的标签需登录，必须声明在 /api/tags/** 通配之前，
                        // 否则会被下面的 permitAll 放行，currentUser 为 null（字面量路径优先于 /{id}，不会被当成 ID）
                        .requestMatchers(HttpMethod.GET, "/api/tags/following").authenticated()
                        // 推荐域：推荐流依赖个人兴趣画像，需登录；相关推荐走公开的 GET /api/posts/**
                        .requestMatchers("/api/recommendations/**").authenticated()
                        // 内容、问答、评论、搜索的 GET 全部公开
                        .requestMatchers(HttpMethod.GET,
                                "/api/posts/**", "/api/boards/**", "/api/tags/**",
                                "/api/questions/**", "/api/answers/**",
                                "/api/comments/**", "/api/answer-comments/**", "/api/question-comments/**",
                                "/api/search/**").permitAll()
                        // 治理域：后台整体要求版主/管理员；方法级 @PreAuthorize 再做一层
                        .requestMatchers("/api/admin/**").hasAnyRole("MODERATOR", "ADMIN")
                        // 帖子配图由浏览器 <img> 直接加载（不带 Authorization），因此只放行只读方法；
                        // 上传 / 删除等写操作仍落到 anyRequest().authenticated()，由业务层校验作者
                        .requestMatchers(HttpMethod.GET, "/uploads/**").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/uploads/**").permitAll()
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

    /**
     * 关闭 JwtAuthenticationFilter 的 Servlet 容器级自动注册，
     * 使它只在安全过滤链中出现一次（避免重复执行）。
     */
    @Bean
    public FilterRegistrationBean<JwtAuthenticationFilter> jwtFilterRegistration(JwtAuthenticationFilter filter) {
        FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}

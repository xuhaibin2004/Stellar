package com.stellarloft.security.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.security.JwtAuthenticationFilter;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.JwtTokenProvider;
import com.stellarloft.security.RestAccessDeniedHandler;
import com.stellarloft.security.RestAuthenticationEntryPoint;
import com.stellarloft.security.revocation.InMemoryTokenRevocationStore;
import com.stellarloft.security.revocation.RedisTokenRevocationStore;
import com.stellarloft.security.revocation.TokenRevocationStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * common-security 自动配置：注册 JWT 属性、签发/解析器、认证过滤器、令牌吊销存储与统一 401/403 响应。
 *
 * <p>通过 {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}
 * 生效，服务模块无需再在启动类扫描 {@code com.stellarloft.security}，
 * 也无需手动 {@code @EnableConfigurationProperties(JwtProperties.class)}。
 * 所有 Bean 均带 {@link ConditionalOnMissingBean}，服务可自行覆盖任意组件。
 *
 * <p>吊销存储按 {@code stellar.redis.enabled} 二选一：为 {@code true} 时用 Redis（多实例共享），
 * 缺省或为 {@code false} 时退回进程内实现（单机 / 单测）。
 */
@AutoConfiguration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtSecurityAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public JwtTokenProvider jwtTokenProvider(JwtProperties properties) {
        return new JwtTokenProvider(properties);
    }

    /**
     * 非 dev 环境拒绝「源码公开的 dev 默认密钥」与过短密钥。
     *
     * <p>顺序上先于 {@link JwtTokenProvider} 的实际使用（{@code @PostConstruct} 在 Bean 初始化时执行，
     * 两者都在启动期失败，行为一致）；单独成 Bean 是为了让 5 个服务统一生效、无需各自配置。
     */
    @Bean
    @ConditionalOnMissingBean
    public JwtSecretGuard jwtSecretGuard(JwtProperties properties, Environment environment) {
        return new JwtSecretGuard(properties, environment);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
    public TokenRevocationStore inMemoryTokenRevocationStore() {
        return new InMemoryTokenRevocationStore();
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
    public TokenRevocationStore redisTokenRevocationStore(StringRedisTemplate redisTemplate) {
        return new RedisTokenRevocationStore(redisTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtAuthenticationFilter jwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider,
                                                           TokenRevocationStore revocationStore) {
        return new JwtAuthenticationFilter(jwtTokenProvider, revocationStore);
    }

    @Bean
    @ConditionalOnMissingBean
    public RestAuthenticationEntryPoint restAuthenticationEntryPoint(ObjectMapper objectMapper) {
        return new RestAuthenticationEntryPoint(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public RestAccessDeniedHandler restAccessDeniedHandler(ObjectMapper objectMapper) {
        return new RestAccessDeniedHandler(objectMapper);
    }
}

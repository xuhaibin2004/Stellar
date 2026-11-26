package com.stellarloft.common.config;

import com.stellarloft.common.redis.RedisLeaseLock;
import com.stellarloft.common.redis.RedisSlidingWindow;
import com.stellarloft.common.redis.RedisStartupCheck;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis 支撑装配：仅在 {@code stellar.redis.enabled=true} 时注册。
 *
 * <p>开关的语义是「要么全 Redis、要么全内存」：各服务的限流器用一对互斥的
 * {@code @ConditionalOnProperty}（true → Redis 实现，false/缺省 → 内存实现），
 * 因此关掉开关就等价于本类不生效，服务行为回到单机版本。
 *
 * <p>与其他 common-web 配置类同处 {@code com.stellarloft.common.config}，
 * 由各服务启动类的 {@code scanBasePackages} 包含 {@code com.stellarloft.common} 时生效。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisSupportConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public RedisSlidingWindow redisSlidingWindow(StringRedisTemplate stringRedisTemplate) {
        return new RedisSlidingWindow(stringRedisTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public RedisLeaseLock redisLeaseLock(StringRedisTemplate stringRedisTemplate) {
        return new RedisLeaseLock(stringRedisTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public RedisStartupCheck redisStartupCheck(
            StringRedisTemplate stringRedisTemplate,
            @Value("${spring.data.redis.host:}") String host,
            @Value("${spring.data.redis.port:6379}") String port,
            @Value("${spring.data.redis.database:0}") String database) {
        return new RedisStartupCheck(stringRedisTemplate, host, port, database);
    }
}

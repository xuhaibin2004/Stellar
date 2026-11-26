package com.stellarloft.common.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.cache.CacheStore;
import com.stellarloft.common.cache.InMemoryCacheStore;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.cache.RedisCacheStore;
import com.stellarloft.common.cache.UserSnapshotCache;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 通用缓存装配：与限流 / 吊销用同一个开关 {@code stellar.redis.enabled}。
 *
 * <p>本类<b>不带类级条件</b>：无论开关真假都要注册 {@link JsonCache} 与
 * {@link UserSnapshotCache}（业务代码只依赖它们），由 {@link CacheStore} 的两个互斥实现决定
 * 底层是 Redis 还是进程内 Map。这样「关掉 Redis」不会导致缓存相关的 Bean 缺失。
 */
@Configuration(proxyBeanMethods = false)
public class CacheSupportConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
    public CacheStore inMemoryCacheStore() {
        return new InMemoryCacheStore();
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
    public CacheStore redisCacheStore(StringRedisTemplate stringRedisTemplate) {
        return new RedisCacheStore(stringRedisTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public JsonCache jsonCache(ObjectMapper objectMapper, CacheStore cacheStore) {
        return new JsonCache(objectMapper, cacheStore);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserSnapshotCache userSnapshotCache(JsonCache jsonCache) {
        return new UserSnapshotCache(jsonCache);
    }
}

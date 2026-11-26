package com.stellarloft.common.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.cache.CacheStore;
import com.stellarloft.common.cache.InMemoryCacheStore;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.cache.RedisCacheStore;
import com.stellarloft.common.cache.UserSnapshotCache;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CacheSupportConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CacheSupportConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void defaultsToInMemoryStoreWithoutRedis() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(CacheStore.class);
            assertThat(context.getBean(CacheStore.class)).isInstanceOf(InMemoryCacheStore.class);
            assertThat(context).hasSingleBean(JsonCache.class);
            assertThat(context).hasSingleBean(UserSnapshotCache.class);
        });
    }

    @Test
    void usesRedisStoreWhenRedisIsEnabled() {
        runner.withPropertyValues("stellar.redis.enabled=true")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(CacheStore.class);
                    assertThat(context.getBean(CacheStore.class)).isInstanceOf(RedisCacheStore.class);
                });
    }

    @Test
    void keepsInMemoryStoreWhenRedisIsExplicitlyDisabled() {
        runner.withPropertyValues("stellar.redis.enabled=false")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> assertThat(context.getBean(CacheStore.class))
                        .isInstanceOf(InMemoryCacheStore.class));
    }

    @Test
    void registersJsonCacheAndSnapshotCacheUnderRedisModeToo() {
        runner.withPropertyValues("stellar.redis.enabled=true")
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(JsonCache.class);
                    assertThat(context).hasSingleBean(UserSnapshotCache.class);
                });
    }
}

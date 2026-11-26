package com.stellarloft.content.support.view;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 多实例浏览去重：{@code SET key 1 NX EX ttl}，一次往返完成「判断 + 占位」。
 *
 * <p>不能用 {@code hasKey} + {@code set} 两步：并发首访会同时看到「不存在」而双计数。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisViewDeduper implements ViewDeduper {

    private final StringRedisTemplate redis;

    public RedisViewDeduper(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public boolean markFirstView(String key, Duration ttl) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, "1", ttl));
    }
}

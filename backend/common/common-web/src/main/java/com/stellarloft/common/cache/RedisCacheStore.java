package com.stellarloft.common.cache;

import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Optional;

/**
 * Redis 缓存实现：多实例共享，服务重启后仍在。
 *
 * <p>本类<b>不吞异常</b>——连接失败会照常抛出，由 {@link JsonCache} 统一降级为「未命中」，
 * 这样「读缓存」永远不会因为 Redis 故障把业务请求打成 500。
 */
public class RedisCacheStore implements CacheStore {

    private final StringRedisTemplate redis;

    public RedisCacheStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<String> get(String key) {
        return Optional.ofNullable(redis.opsForValue().get(key));
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        if (key == null || value == null) {
            return;
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            redis.delete(key);
            return;
        }
        redis.opsForValue().set(key, value, ttl);
    }

    @Override
    public void evict(String key) {
        if (key != null) {
            redis.delete(key);
        }
    }

    @Override
    public long increment(String key) {
        Long value = redis.opsForValue().increment(key);
        return value == null ? 0L : value;
    }
}

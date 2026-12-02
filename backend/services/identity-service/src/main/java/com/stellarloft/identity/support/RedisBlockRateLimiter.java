package com.stellarloft.identity.support;

import com.stellarloft.common.redis.RedisSlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 多实例屏蔽操作频控：计数放 Redis，跨实例共享。
 * 语义与 {@link InMemoryBlockRateLimiter} 一致。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisBlockRateLimiter implements BlockRateLimiter {

    /** 键空间前缀：与账号 / 登录限流隔离 */
    private static final String KEY_PREFIX = "rl:identity:block:";

    private final RedisSlidingWindow window;

    public RedisBlockRateLimiter(RedisSlidingWindow window) {
        this.window = window;
    }

    @Override
    public boolean tryAcquire(String key, int limit, Duration window) {
        return this.window.tryAcquire(KEY_PREFIX + key, limit, window);
    }
}

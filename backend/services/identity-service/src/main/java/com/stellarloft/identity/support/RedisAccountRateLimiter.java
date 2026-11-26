package com.stellarloft.identity.support;

import com.stellarloft.common.redis.RedisSlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 多实例 IP 维度限流（找回 / 重置密码）：计数放 Redis，跨实例共享。
 * 语义与 {@link InMemoryAccountRateLimiter} 一致：窗口内已放行 &gt;= limit 时拒绝且不记录。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisAccountRateLimiter implements AccountRateLimiter {

    /** 键空间前缀：区分服务与用途，避免不同服务共用裸 key 撞车 */
    private static final String KEY_PREFIX = "rl:identity:account:";

    private final RedisSlidingWindow window;

    public RedisAccountRateLimiter(RedisSlidingWindow window) {
        this.window = window;
    }

    @Override
    public boolean tryAcquire(String key, int limit, Duration window) {
        return this.window.tryAcquire(KEY_PREFIX + key, limit, window);
    }
}

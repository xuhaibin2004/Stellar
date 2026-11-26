package com.stellarloft.identity.support;

import com.stellarloft.common.redis.InMemorySlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * 单机滑动窗口限流：只用于 IP 维度的「找回 / 重置」；用户维度密码失败仍用 LoginRateLimiter。
 * 由 {@link InMemorySlidingWindow} 做按分钟节流的全局过期清扫，避免高基数 IP 键常驻。
 *
 * <p>{@code stellar.redis.enabled=true} 时由 {@link RedisAccountRateLimiter} 接管。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryAccountRateLimiter implements AccountRateLimiter {

    private final InMemorySlidingWindow window;

    public InMemoryAccountRateLimiter() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryAccountRateLimiter(Clock clock) {
        this.window = new InMemorySlidingWindow(clock);
    }

    @Override
    public boolean tryAcquire(String key, int limit, Duration window) {
        return this.window.tryAcquire(key, limit, window);
    }
}

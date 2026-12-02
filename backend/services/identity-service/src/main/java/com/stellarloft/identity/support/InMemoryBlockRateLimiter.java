package com.stellarloft.identity.support;

import com.stellarloft.common.redis.InMemorySlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * 单机屏蔽操作频控；{@code stellar.redis.enabled=true} 时由 {@link RedisBlockRateLimiter} 接管。
 *
 * <p>沿用 {@link InMemoryAccountRateLimiter} 的实现与 {@link InMemorySlidingWindow} 的按分钟清扫。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryBlockRateLimiter implements BlockRateLimiter {

    private final InMemorySlidingWindow window;

    public InMemoryBlockRateLimiter() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryBlockRateLimiter(Clock clock) {
        this.window = new InMemorySlidingWindow(clock);
    }

    @Override
    public boolean tryAcquire(String key, int limit, Duration window) {
        return this.window.tryAcquire(key, limit, window);
    }
}

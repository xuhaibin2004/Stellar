package com.stellarloft.identity.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.InMemorySlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * 单机内存登录限流：滑动时间窗（ConcurrentHashMap + 时间戳队列）。
 *
 * <p>默认策略为「同一 key 在 1 分钟内最多 5 次失败；成功登录清零」；
 * 带 {@code limit}/{@code window} 的重载供纯账号 / 纯 IP 维度使用，窗口长度由调用方指定，
 * 因此队列淘汰按「本次调用传入的窗口」计算（同一 key 的策略固定，不会互相干扰）。
 *
 * <p>{@code stellar.redis.enabled=true} 时由 {@link RedisLoginRateLimiter} 接管（多实例共享计数）；
 * 未配置或为 false 时用本实现，保证没有 Redis 也能跑通单机与单测。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryLoginRateLimiter implements LoginRateLimiter {

    /** 窗口内最大尝试次数（默认策略） */
    public static final int MAX_FAILURES = 5;

    /** 滑动窗口长度：1 分钟（默认策略） */
    static final long WINDOW_MILLIS = 60_000L;

    private final InMemorySlidingWindow window;

    public InMemoryLoginRateLimiter() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryLoginRateLimiter(Clock clock) {
        this.window = new InMemorySlidingWindow(clock);
    }

    @Override
    public void tryAcquire(String key) {
        tryAcquire(key, MAX_FAILURES, Duration.ofMillis(WINDOW_MILLIS));
    }

    @Override
    public void reset(String key) {
        window.clear(key);
    }

    @Override
    public void tryAcquire(String key, int limit, Duration window) {
        if (limit <= 0) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
        if (!this.window.tryAcquire(key, limit, window)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
    }

    @Override
    public void tryAcquireAll(List<Dimension> dimensions) {
        if (dimensions == null || dimensions.isEmpty()) {
            return;
        }
        for (Dimension d : dimensions) {
            if (d.limit() <= 0) {
                throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
            }
        }
        List<InMemorySlidingWindow.LimitRule> rules = dimensions.stream()
                .map(d -> new InMemorySlidingWindow.LimitRule(d.key(), d.limit(), d.window()))
                .toList();
        if (!window.tryAcquireAll(rules)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
    }
}

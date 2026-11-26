package com.stellarloft.content.support.view;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 单实例浏览去重：{@code stellar.redis.enabled=false} 时的降级实现。
 *
 * <p>只在进程内有效——多实例部署时同一个访问者可能被不同实例各计一次，
 * 这是关闭 Redis 的已知代价（与限流降级同理）。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryViewDeduper implements ViewDeduper {

    private static final long SWEEP_INTERVAL_MILLIS = 60_000L;

    private final ConcurrentHashMap<String, Long> expireAtMillis = new ConcurrentHashMap<>();
    private final Clock clock;
    private final AtomicLong lastSweepAt = new AtomicLong(0L);

    public InMemoryViewDeduper() {
        this(Clock.systemUTC());
    }

    /** 可注入时钟，供单测把时间推到过期之后 */
    public InMemoryViewDeduper(Clock clock) {
        this.clock = clock;
    }

    @Override
    public boolean markFirstView(String key, Duration ttl) {
        long now = clock.millis();
        maybeSweep(now);
        long expireAt = now + Math.max(1L, ttl.toMillis());
        AtomicBoolean first = new AtomicBoolean(false);
        expireAtMillis.compute(key, (k, current) -> {
            if (current == null || current <= now) {
                first.set(true);
                return expireAt;
            }
            return current;
        });
        return first.get();
    }

    /** 仅供单测断言清扫效果 */
    int size() {
        return expireAtMillis.size();
    }

    private void maybeSweep(long now) {
        long last = lastSweepAt.get();
        if (now - last < SWEEP_INTERVAL_MILLIS || !lastSweepAt.compareAndSet(last, now)) {
            return;
        }
        expireAtMillis.entrySet().removeIf(entry -> entry.getValue() <= now);
    }
}

package com.stellarloft.identity.support;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单机内存 OAuth state 存储：无 Redis 时的实现，也用于单元测试。
 *
 * <p>{@code stellar.redis.enabled=true} 时由 {@link RedisOAuthStateStore} 接管。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryOAuthStateStore implements OAuthStateStore {

    /** 内存条目超过阈值时顺手清理已过期条目，防止异常流量下无限增长 */
    private static final int CLEANUP_THRESHOLD = 1024;

    private final Clock clock;
    private final ConcurrentHashMap<String, Entry> states = new ConcurrentHashMap<>();

    @Autowired
    public InMemoryOAuthStateStore() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryOAuthStateStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void save(String state, OAuthStatePayload payload, Duration ttl) {
        if (state == null || state.isBlank() || payload == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("OAuth state 参数不合法");
        }
        long now = clock.millis();
        if (states.size() >= CLEANUP_THRESHOLD) {
            states.entrySet().removeIf(e -> now > e.getValue().expireAtMillis());
        }
        states.put(state, new Entry(payload, now + ttl.toMillis()));
    }

    @Override
    public Optional<OAuthStatePayload> consume(String state) {
        if (state == null || state.isBlank()) {
            return Optional.empty();
        }
        Entry removed = states.remove(state);
        if (removed == null || clock.millis() > removed.expireAtMillis()) {
            return Optional.empty();
        }
        return Optional.of(removed.payload());
    }

    private record Entry(OAuthStatePayload payload, long expireAtMillis) {
    }
}

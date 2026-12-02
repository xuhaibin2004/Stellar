package com.stellarloft.security.revocation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 单机内存的吊销状态：无 Redis 时的实现，也用于单元测试。
 *
 * <p>只在本进程内有效——多实例部署时登出只影响当前实例，因此生产环境应启用 Redis 实现
 * （{@code stellar.redis.enabled=true}）。所有条目都带过期时间并惰性清理，
 * 不需要后台线程，也不会无限增长。
 */
public class InMemoryTokenRevocationStore implements TokenRevocationStore {

    private static final long SWEEP_INTERVAL_MILLIS = 60_000L;

    private final Clock clock;
    private final ConcurrentHashMap<Long, RevokedAfter> minIat = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> blacklist = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> revokedSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> usedChallenges = new ConcurrentHashMap<>();
    private final AtomicLong lastSweepAt = new AtomicLong(0L);

    public InMemoryTokenRevocationStore() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryTokenRevocationStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void revokeAll(Long userId, Duration ttl) {
        if (userId == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return;
        }
        maybeSweep();
        long now = clock.millis();
        // iat 在 JWT 里是秒级 NumericDate：吊销时刻向下取整到秒，
        // 否则「同一秒内新签发」的 token 会被误判为已吊销（刚登录就被 401）
        minIat.put(userId, new RevokedAfter(truncateToSecond(now), now + ttl.toMillis()));
    }

    private static long truncateToSecond(long millis) {
        return millis / 1000L * 1000L;
    }

    @Override
    public boolean isIssuedBeforeRevocation(Long userId, Instant issuedAt) {
        if (userId == null || issuedAt == null) {
            return false;
        }
        maybeSweep();
        RevokedAfter revoked = minIat.get(userId);
        if (revoked == null) {
            return false;
        }
        if (clock.millis() > revoked.expireAtMillis()) {
            // 更早签发的 token 都已自然过期，这条记录可以丢了
            minIat.remove(userId, revoked);
            return false;
        }
        return truncateToSecond(issuedAt.toEpochMilli()) < revoked.minIatMillis();
    }

    @Override
    public void blacklist(String jti, Duration ttl) {
        if (jti == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return;
        }
        maybeSweep();
        blacklist.put(jti, clock.millis() + ttl.toMillis());
    }

    @Override
    public boolean isBlacklisted(String jti) {
        if (jti == null) {
            return false;
        }
        maybeSweep();
        Long expireAt = blacklist.get(jti);
        if (expireAt == null) {
            return false;
        }
        if (clock.millis() > expireAt) {
            blacklist.remove(jti, expireAt);
            return false;
        }
        return true;
    }

    @Override
    public void revokeSession(String sessionId, Duration ttl) {
        if (sessionId == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return;
        }
        maybeSweep();
        revokedSessions.put(sessionId, clock.millis() + ttl.toMillis());
    }

    @Override
    public boolean isSessionRevoked(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        maybeSweep();
        Long expireAt = revokedSessions.get(sessionId);
        if (expireAt == null) {
            return false;
        }
        if (clock.millis() > expireAt) {
            revokedSessions.remove(sessionId, expireAt);
            return false;
        }
        return true;
    }

    @Override
    public boolean markChallengeUsed(String jti, Duration ttl) {
        if (jti == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return false;
        }
        maybeSweep();
        long now = clock.millis();
        long expireAt = now + ttl.toMillis();
        while (true) {
            Long existing = usedChallenges.putIfAbsent(jti, expireAt);
            if (existing == null) {
                return true;
            }
            if (now > existing) {
                // 已过期的记录：替换后重新视为首次使用
                if (usedChallenges.replace(jti, existing, expireAt)) {
                    return true;
                }
                continue;
            }
            return false;
        }
    }

    /** 吊销记录：最小可信签发时间 + 记录自身的过期时间 */
    private record RevokedAfter(long minIatMillis, long expireAtMillis) {
    }

    /** 仅供单测断言清扫效果 */
    int size() {
        return minIat.size() + blacklist.size() + revokedSessions.size() + usedChallenges.size();
    }

    private void maybeSweep() {
        long now = clock.millis();
        long last = lastSweepAt.get();
        if (now - last < SWEEP_INTERVAL_MILLIS || !lastSweepAt.compareAndSet(last, now)) {
            return;
        }
        minIat.entrySet().removeIf(entry -> now > entry.getValue().expireAtMillis());
        blacklist.entrySet().removeIf(entry -> now > entry.getValue());
        revokedSessions.entrySet().removeIf(entry -> now > entry.getValue());
        usedChallenges.entrySet().removeIf(entry -> now > entry.getValue());
    }
}

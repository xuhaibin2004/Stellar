package com.stellarloft.security.revocation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Redis 实现的吊销状态：多实例共享，登出 / 改密后所有实例同时生效。
 *
 * <p>键空间：
 * <ul>
 *   <li>{@code auth:user:min_iat:{userId}} → 最小可信签发时间（epoch millis），TTL = access token 有效期</li>
 *   <li>{@code auth:jwt:blacklist:{jti}} → 已登出的单个 token，TTL = 剩余有效期</li>
 *   <li>{@code auth:session:revoked:{sessionId}} → 已下线的登录设备，TTL = access token 有效期</li>
 *   <li>{@code auth:2fa:challenge_used:{jti}} → 挑战令牌已消费标记，TTL = 挑战有效期</li>
 * </ul>
 *
 * <p>普通吊销（min_iat / 单 token / 单会话）在 Redis 不可用时按「未吊销」处理并打节流 WARN：
 * 吊销失效只影响「立刻踢人」的时效（token 仍会自然过期），而 fail-closed 会让所有请求 401。
 * 挑战令牌消费是唯一例外：存储不可用时必须 fail-closed，否则 2FA 挑战可被无限重放。
 */
public class RedisTokenRevocationStore implements TokenRevocationStore {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenRevocationStore.class);

    private static final String MIN_IAT_KEY = "auth:user:min_iat:";
    private static final String BLACKLIST_KEY = "auth:jwt:blacklist:";
    private static final String SESSION_KEY = "auth:session:revoked:";
    private static final String CHALLENGE_KEY = "auth:2fa:challenge_used:";

    /** 降级日志的最小间隔（毫秒） */
    private static final long WARN_INTERVAL_MILLIS = 60_000L;

    private final StringRedisTemplate redis;
    private final AtomicLong lastWarnAt = new AtomicLong(0L);
    private final AtomicLong lastChallengeWarnAt = new AtomicLong(0L);

    public RedisTokenRevocationStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void revokeAll(Long userId, Duration ttl) {
        if (userId == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return;
        }
        try {
            // iat 是秒级 NumericDate：吊销时刻向下取整到秒，避免误杀同一秒内新签发的 token
            long minIatMillis = System.currentTimeMillis() / 1000L * 1000L;
            redis.opsForValue().set(MIN_IAT_KEY + userId, String.valueOf(minIatMillis), ttl);
        } catch (RuntimeException e) {
            warnOnce(e);
        }
    }

    @Override
    public boolean isIssuedBeforeRevocation(Long userId, Instant issuedAt) {
        if (userId == null || issuedAt == null) {
            return false;
        }
        try {
            String value = redis.opsForValue().get(MIN_IAT_KEY + userId);
            if (value == null) {
                return false;
            }
            // 与写入侧对齐到秒，避免亚秒精度造成的误判
            long issuedAtMillis = issuedAt.toEpochMilli() / 1000L * 1000L;
            return issuedAtMillis < Long.parseLong(value);
        } catch (RuntimeException e) {
            warnOnce(e);
            return false;
        }
    }

    @Override
    public void blacklist(String jti, Duration ttl) {
        if (jti == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return;
        }
        try {
            redis.opsForValue().set(BLACKLIST_KEY + jti, "1", ttl);
        } catch (RuntimeException e) {
            warnOnce(e);
        }
    }

    @Override
    public boolean isBlacklisted(String jti) {
        if (jti == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redis.hasKey(BLACKLIST_KEY + jti));
        } catch (RuntimeException e) {
            warnOnce(e);
            return false;
        }
    }

    @Override
    public void revokeSession(String sessionId, Duration ttl) {
        if (sessionId == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return;
        }
        try {
            redis.opsForValue().set(SESSION_KEY + sessionId, "1", ttl);
        } catch (RuntimeException e) {
            warnOnce(e);
        }
    }

    @Override
    public boolean isSessionRevoked(String sessionId) {
        if (sessionId == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redis.hasKey(SESSION_KEY + sessionId));
        } catch (RuntimeException e) {
            warnOnce(e);
            return false;
        }
    }

    @Override
    public boolean markChallengeUsed(String jti, Duration ttl) {
        if (jti == null || ttl == null || ttl.isNegative() || ttl.isZero()) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(CHALLENGE_KEY + jti, "1", ttl));
        } catch (RuntimeException e) {
            warnChallengeOnce(e);
            // fail-closed：存储不可用时按「已使用」处理，禁止挑战令牌重放
            return false;
        }
    }

    private void warnOnce(RuntimeException e) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarnAt.compareAndSet(last, now)) {
            log.warn("Redis 吊销状态不可用，按未吊销处理（token 仍会自然过期）: {}", e.getMessage());
        }
    }

    private void warnChallengeOnce(RuntimeException e) {
        long now = System.currentTimeMillis();
        long last = lastChallengeWarnAt.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastChallengeWarnAt.compareAndSet(last, now)) {
            log.warn("Redis 挑战令牌状态不可用，按已使用处理（fail-closed）: {}", e.getMessage());
        }
    }
}

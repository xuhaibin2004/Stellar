package com.stellarloft.identity.support;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单机内存验证码存储：无 Redis 时的实现，也用于单元测试。
 *
 * <p>语义与 {@link RedisRegistrationCodeStore} 完全一致（比对 / 失败累加 / 达上限作废），
 * 差别只在并发控制手段：这里用 {@code synchronized}，Redis 用 Lua 原子脚本。
 * 多实例部署必须开启 Redis，否则验证码只在发码的那台机器上有效。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryRegistrationCodeStore implements RegistrationCodeStore {

    /** 条目超过阈值时顺手清理过期项，防止异常流量下无限增长 */
    private static final int CLEANUP_THRESHOLD = 1024;

    private final Clock clock;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    @Autowired
    public InMemoryRegistrationCodeStore() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryRegistrationCodeStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void save(String key, String codeHash, Duration ttl) {
        if (key == null || key.isBlank() || codeHash == null || codeHash.isBlank()) {
            throw new IllegalArgumentException("验证码存储参数不合法");
        }
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("验证码有效期不合法");
        }
        long now = clock.millis();
        if (entries.size() >= CLEANUP_THRESHOLD) {
            entries.entrySet().removeIf(e -> now > e.getValue().expireAtMillis());
        }
        entries.put(key, new Entry(codeHash, 0, now + ttl.toMillis()));
    }

    @Override
    public synchronized VerifyOutcome verify(String key, String codeHash, int maxAttempts) {
        if (key == null || key.isBlank() || codeHash == null || codeHash.isBlank()) {
            return VerifyOutcome.MISSING;
        }
        long now = clock.millis();
        Entry entry = entries.get(key);
        if (entry == null) {
            return VerifyOutcome.MISSING;
        }
        if (now > entry.expireAtMillis()) {
            entries.remove(key);
            return VerifyOutcome.MISSING;
        }
        if (entry.codeHash().equals(codeHash)) {
            // 成功不删除、不累加：允许用户名冲突后用同一个正确码重试
            return VerifyOutcome.MATCHED;
        }
        int attempts = entry.attempts() + 1;
        if (attempts >= Math.max(1, maxAttempts)) {
            entries.remove(key);
        } else {
            entries.put(key, new Entry(entry.codeHash(), attempts, entry.expireAtMillis()));
        }
        return VerifyOutcome.MISMATCHED;
    }

    @Override
    public synchronized void consume(String key) {
        if (key != null && !key.isBlank()) {
            entries.remove(key);
        }
    }

    private record Entry(String codeHash, int attempts, long expireAtMillis) {
    }
}

package com.stellarloft.common.redis;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Redis 分布式租约锁：SET NX PX 获取，Lua 按 owner 续期与释放。 */
@Slf4j
public class RedisLeaseLock {

    private static final RedisScript<Long> RENEW_SCRIPT = script("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('PEXPIRE', KEYS[1], ARGV[2])
            end
            return 0
            """);

    private static final RedisScript<Long> RELEASE_SCRIPT = script("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              return redis.call('DEL', KEYS[1])
            end
            return 0
            """);

    private final StringRedisTemplate redis;

    public RedisLeaseLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public Optional<Lease> tryAcquire(String key, Duration ttl) {
        if (!StringUtils.hasText(key)) {
            throw new IllegalArgumentException("租约 key 不能为空");
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("租约 TTL 必须为正数");
        }
        String owner = UUID.randomUUID().toString();
        Boolean acquired = redis.opsForValue().setIfAbsent(key, owner, ttl);
        return Boolean.TRUE.equals(acquired) ? Optional.of(new Lease(key, owner, ttl)) : Optional.empty();
    }

    public final class Lease implements AutoCloseable {
        private final String key;
        private final String owner;
        private final Duration ttl;
        private final AtomicBoolean closed = new AtomicBoolean();

        private Lease(String key, String owner, Duration ttl) {
            this.key = key;
            this.owner = owner;
            this.ttl = ttl;
        }

        public boolean renew() {
            if (closed.get()) {
                return false;
            }
            Long renewed = redis.execute(RENEW_SCRIPT, List.of(key), owner, String.valueOf(ttl.toMillis()));
            return renewed != null && renewed == 1L;
        }

        public void release() {
            if (closed.compareAndSet(false, true)) {
                try {
                    redis.execute(RELEASE_SCRIPT, List.of(key), owner);
                } catch (RuntimeException e) {
                    log.warn("Redis 租约释放失败，等待 TTL 自动过期: key={}, err={}", key, e.getClass().getSimpleName());
                }
            }
        }

        @Override
        public void close() {
            release();
        }
    }

    private static RedisScript<Long> script(String text) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(text);
        script.setResultType(Long.class);
        return script;
    }
}

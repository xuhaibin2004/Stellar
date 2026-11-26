package com.stellarloft.common.cache;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 进程内缓存实现：无 Redis 时的降级路径，也是单测默认实现。
 *
 * <p>过期是<b>惰性</b>的：只有读写到某个键时才判断并顺手清理，
 * 没有后台清扫线程（缓存条目数量受键空间约束，不会无限增长）。
 */
public class InMemoryCacheStore implements CacheStore {

    /** 无 TTL 的条目（超大 TTL 溢出保护）用这个哨兵值，永不过期 */
    private static final long NEVER_EXPIRE = Long.MAX_VALUE;
    /** 自增计数器默认 TTL：避免动态高基数计数器永久驻留 */
    private static final Duration DEFAULT_COUNTER_TTL = Duration.ofHours(24);
    /** 全局清扫最小间隔 */
    private static final long SWEEP_INTERVAL_MILLIS = 60_000L;

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final Clock clock;
    private final AtomicLong lastSweepAt = new AtomicLong(0L);

    public InMemoryCacheStore() {
        this(Clock.systemUTC());
    }

    /** 可注入时钟，供单测把时间推到过期之后 */
    public InMemoryCacheStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Optional<String> get(String key) {
        maybeSweep();
        Entry entry = entries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (isExpired(entry)) {
            entries.remove(key, entry);
            return Optional.empty();
        }
        return Optional.of(entry.value());
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        if (key == null || value == null) {
            return;
        }
        maybeSweep();
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            // 非正 TTL 的语义是「不要缓存」，顺手清掉旧值避免读到过期数据
            entries.remove(key);
            return;
        }
        entries.put(key, new Entry(value, expireAt(ttl)));
    }

    @Override
    public void evict(String key) {
        if (key != null) {
            entries.remove(key);
        }
    }

    @Override
    public long increment(String key) {
        maybeSweep();
        // compute 在同一个键上串行执行，等价于 Redis 的原子 INCR；
        // 已有条目保留原过期时间，没有则建一个 24h 计数器，避免永久驻留
        Entry updated = entries.compute(key, (k, current) -> {
            if (current == null || isExpired(current)) {
                return new Entry("1", expireAt(DEFAULT_COUNTER_TTL));
            }
            long next = parse(current.value()) + 1L;
            return new Entry(Long.toString(next), current.expireAtMillis());
        });
        return parse(updated == null ? null : updated.value());
    }

    private boolean isExpired(Entry entry) {
        return entry.expireAtMillis() != NEVER_EXPIRE && clock.millis() >= entry.expireAtMillis();
    }

    private long expireAt(Duration ttl) {
        long millis = clock.millis();
        long ttlMillis = ttl.toMillis();
        // 溢出保护：超大 TTL 视作永不过期
        return ttlMillis > NEVER_EXPIRE - millis ? NEVER_EXPIRE : millis + ttlMillis;
    }

    /** 仅供单测断言清扫效果 */
    int size() {
        return entries.size();
    }

    private void maybeSweep() {
        long now = clock.millis();
        long last = lastSweepAt.get();
        if (now - last < SWEEP_INTERVAL_MILLIS || !lastSweepAt.compareAndSet(last, now)) {
            return;
        }
        entries.entrySet().removeIf(entry -> isExpired(entry.getValue(), now));
    }

    private boolean isExpired(Entry entry, long now) {
        return entry.expireAtMillis() != NEVER_EXPIRE && now >= entry.expireAtMillis();
    }

    private static long parse(String value) {
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private record Entry(String value, long expireAtMillis) {
    }
}

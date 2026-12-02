package com.stellarloft.common.redis;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryLeaseLock implements LeaseLock<InMemoryLeaseLock.MemoryLease> {

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    @Override
    public Optional<MemoryLease> tryAcquire(String key, Duration ttl) {
        if (key == null || key.isBlank() || ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("lease key 和 ttl 必须有效");
        }
        long ttlNanos = ttl.toNanos();
        Entry candidate = new Entry();
        Entry selected = entries.compute(key, (ignored, current) -> {
            long now = System.nanoTime();
            if (current != null && current.deadlineNanos - now > 0) {
                return current;
            }
            candidate.deadlineNanos = now + ttlNanos;
            return candidate;
        });
        return selected == candidate ? Optional.of(new MemoryLease(key, candidate, ttlNanos)) : Optional.empty();
    }

    public final class MemoryLease implements LeaseLock.Lease {
        private final String key;
        private final Entry entry;
        private final long ttlNanos;
        private boolean closed;

        private MemoryLease(String key, Entry entry, long ttlNanos) {
            this.key = key;
            this.entry = entry;
            this.ttlNanos = ttlNanos;
        }

        @Override
        public synchronized boolean renew() {
            if (closed) {
                return false;
            }
            return entries.computeIfPresent(key, (ignored, current) -> {
                if (current != entry) {
                    return current;
                }
                long now = System.nanoTime();
                if (entry.deadlineNanos - now <= 0) {
                    return null;
                }
                entry.deadlineNanos = now + ttlNanos;
                return entry;
            }) == entry;
        }

        @Override
        public synchronized void release() {
            if (!closed) {
                closed = true;
                entries.remove(key, entry);
            }
        }

        @Override
        public void close() {
            release();
        }
    }

    private static final class Entry {
        private long deadlineNanos;
    }
}

package com.stellarloft.common.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class JsonCacheTest {

    private final FakeStore store = new FakeStore();
    private final JsonCache cache = new JsonCache(new ObjectMapper(), store);

    @Test
    void jitterStaysWithinTenPercentOfBaseTtl() {
        Duration base = Duration.ofMinutes(10);
        for (int i = 0; i < 500; i++) {
            long actual = JsonCache.jitter(base).toMillis();
            assertThat(actual).isBetween(base.toMillis() * 9 / 10, base.toMillis() * 11 / 10 + 1);
        }
    }

    @Test
    void jitterNeverReturnsZeroEvenForTinyTtl() {
        assertThat(JsonCache.jitter(Duration.ofNanos(1)).toMillis()).isGreaterThanOrEqualTo(1L);
    }

    @Test
    void putStoresJsonWithJitteredTtl() {
        cache.put("k", Map.of("a", 1), Duration.ofSeconds(60));

        assertThat(store.values).containsKey("k");
        assertThat(store.ttls.get("k").toMillis()).isBetween(54_000L, 66_001L);
    }

    @Test
    void putSkipsNullValueAndNonPositiveTtl() {
        cache.put("k", null, Duration.ofMinutes(1));
        cache.put("k2", "v", Duration.ZERO);

        assertThat(store.values).isEmpty();
    }

    @Test
    void getReturnsCachedValue() {
        cache.put("k", List.of("a", "b"), Duration.ofMinutes(1));

        assertThat(cache.get("k", new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
        })).contains(List.of("a", "b"));
    }

    @Test
    void getTreatsCorruptJsonAsMissAndEvictsKey() {
        store.values.put("k", "{not-json");

        assertThat(cache.get("k", String.class)).isEmpty();
        assertThat(store.evicted).contains("k");
    }

    @Test
    void getTreatsStoreFailureAsMissWithoutThrowing() {
        store.failure = new IllegalStateException("redis down");

        assertThat(cache.get("k", String.class)).isEmpty();
    }

    @Test
    void putSwallowsStoreFailure() {
        store.failure = new IllegalStateException("redis down");

        cache.put("k", "v", Duration.ofMinutes(1));
    }

    @Test
    void evictIgnoresNullKeyAndSwallowsFailure() {
        cache.evict(null);
        store.failure = new IllegalStateException("redis down");
        cache.evict("k");

        assertThat(store.evicted).isEmpty();
    }

    @Test
    void versionedKeyDefaultsToZeroAndChangesAfterBump() {
        String before = cache.versionedKey("rec:feed", "42");
        assertThat(before).isEqualTo("rec:feed:v0:42");

        cache.bumpVersion("rec:feed");

        assertThat(cache.versionedKey("rec:feed", "42"))
                .startsWith("rec:feed:v")
                .isNotEqualTo(before);
    }

    @Test
    void bumpVersionAfterCommitWaitsForCommit() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            String before = cache.versionedKey("ann:latest", "5");
            cache.bumpVersionAfterCommit("ann:latest");

            assertThat(cache.versionedKey("ann:latest", "5")).isEqualTo(before);

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);

            assertThat(cache.versionedKey("ann:latest", "5"))
                    .isNotEqualTo(before)
                    .startsWith("ann:latest:v");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    /** 记录写入值与 TTL 的假实现，可注入故障模拟 Redis 不可用 */
    private static final class FakeStore implements CacheStore {

        private final Map<String, String> values = new ConcurrentHashMap<>();
        private final Map<String, Duration> ttls = new ConcurrentHashMap<>();
        private final List<String> evicted = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public Optional<String> get(String key) {
            failIfNeeded();
            return Optional.ofNullable(values.get(key));
        }

        @Override
        public void put(String key, String value, Duration ttl) {
            failIfNeeded();
            values.put(key, value);
            ttls.put(key, ttl);
        }

        @Override
        public void evict(String key) {
            failIfNeeded();
            evicted.add(key);
            values.remove(key);
        }

        @Override
        public long increment(String key) {
            failIfNeeded();
            return 0L;
        }

        private void failIfNeeded() {
            if (failure != null) {
                throw failure;
            }
        }
    }
}

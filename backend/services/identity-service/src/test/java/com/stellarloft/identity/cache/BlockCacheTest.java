package com.stellarloft.identity.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.cache.InMemoryCacheStore;
import com.stellarloft.common.cache.JsonCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link BlockCache}：空集合缓存、in 方向截断、双方向驱逐。
 */
class BlockCacheTest {

    private static final String OUT_KEY = "cache:identity:block:out:1";
    private static final String IN_KEY = "cache:identity:block:in:1";

    private InMemoryCacheStore store;
    private BlockCache cache;

    @BeforeEach
    void setUp() {
        store = new InMemoryCacheStore();
        cache = new BlockCache(new JsonCache(new ObjectMapper(), store));
    }

    @Test
    void outCachesEmptyCollectionAndSkipsSecondLoad() {
        AtomicInteger loads = new AtomicInteger();

        assertThat(cache.out(1L, id -> {
            loads.incrementAndGet();
            return List.of();
        })).isEmpty();
        assertThat(cache.out(1L, id -> {
            loads.incrementAndGet();
            return List.of();
        })).isEmpty();

        assertThat(loads).hasValue(1);
        assertThat(store.get(OUT_KEY)).contains("[]");
    }

    @Test
    void inTruncatesOversizedResultBeforeCaching() {
        AtomicInteger loads = new AtomicInteger();

        List<Long> first = cache.in(1L, id -> {
            loads.incrementAndGet();
            return LongStream.range(0, BlockCache.MAX_IN_CACHE + 1L).boxed().toList();
        });
        List<Long> second = cache.in(1L, id -> {
            loads.incrementAndGet();
            return List.of();
        });

        assertThat(first).hasSize(BlockCache.MAX_IN_CACHE);
        assertThat(second).isEqualTo(first);
        assertThat(loads).hasValue(1);
    }

    @Test
    void evictClearsBothDirections() {
        cache.out(1L, id -> List.of(2L));
        cache.in(1L, id -> List.of(3L));

        cache.evict(1L);

        assertThat(store.get(OUT_KEY)).isEmpty();
        assertThat(store.get(IN_KEY)).isEmpty();
    }

    @Test
    void evictUsersAfterCommitRunsImmediatelyOutsideTransaction() {
        cache.out(1L, id -> List.of(2L));
        cache.in(1L, id -> List.of(3L));

        cache.evictUsersAfterCommit(List.of(1L));

        assertThat(store.get(OUT_KEY)).isEmpty();
        assertThat(store.get(IN_KEY)).isEmpty();
    }

    @Test
    void nullUserIdNeverCallsLoader() {
        AtomicInteger loads = new AtomicInteger();

        assertThat(cache.out(null, id -> {
            loads.incrementAndGet();
            return List.of();
        })).isEmpty();
        assertThat(cache.in(null, id -> {
            loads.incrementAndGet();
            return List.of();
        })).isEmpty();

        assertThat(loads).hasValue(0);
    }
}

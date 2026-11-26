package com.stellarloft.common.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.identity.api.AuthorSnapshot;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class UserSnapshotCacheTest {

    private final JsonCache jsonCache = new JsonCache(new ObjectMapper(), new InMemoryCacheStore());
    private final UserSnapshotCache cache = new UserSnapshotCache(jsonCache);

    private static UserBrief brief(long id) {
        return new UserBrief(id, "user" + id, "昵称" + id, null, "USER");
    }

    @Test
    void briefsOnlyLoadsIdsMissingFromCache() {
        // 第一次只取 1 号，把它写进缓存
        cache.briefs(List.of(1L), ids -> Map.of(1L, brief(1L)));

        List<Long> requested = new ArrayList<>();
        Map<Long, UserBrief> result = cache.briefs(List.of(1L, 2L), ids -> {
            requested.addAll(ids);
            return Map.of(2L, brief(2L));
        });

        assertThat(requested).containsExactly(2L);
        assertThat(result).containsOnlyKeys(1L, 2L);
    }

    @Test
    void briefsReturnsEmptyWithoutCallingLoaderForEmptyInput() {
        AtomicInteger calls = new AtomicInteger();
        assertThat(cache.briefs(List.of(), ids -> {
            calls.incrementAndGet();
            return Map.of();
        })).isEmpty();
        assertThat(cache.briefs(null, ids -> {
            calls.incrementAndGet();
            return Map.of();
        })).isEmpty();

        assertThat(calls).hasValue(0);
    }

    @Test
    void briefsSkipsNullEntriesFromLoader() {
        Map<Long, UserBrief> result = cache.briefs(List.of(1L, 2L), ids -> Map.of(1L, brief(1L)));

        assertThat(result).containsOnlyKeys(1L);
    }

    @Test
    void followeesCachesEmptyListWhenLoaderReturnsNull() {
        AtomicInteger calls = new AtomicInteger();
        List<Long> first = cache.followees(7L, id -> {
            calls.incrementAndGet();
            return null;
        });
        List<Long> second = cache.followees(7L, id -> {
            calls.incrementAndGet();
            return List.of(9L);
        });

        assertThat(first).isEmpty();
        assertThat(second).isEmpty();
        assertThat(calls).hasValue(1);
    }

    @Test
    void levelIsCachedAsEnumName() {
        AtomicInteger calls = new AtomicInteger();
        ReputationLevel first = cache.level(3L, id -> {
            calls.incrementAndGet();
            return ReputationLevel.L3;
        });
        ReputationLevel second = cache.level(3L, id -> {
            calls.incrementAndGet();
            return ReputationLevel.L1;
        });

        assertThat(first).isEqualTo(ReputationLevel.L3);
        assertThat(second).isEqualTo(ReputationLevel.L3);
        assertThat(calls).hasValue(1);
    }

    @Test
    void snapshotIsCached() {
        AtomicInteger calls = new AtomicInteger();
        AuthorSnapshot snapshot = new AuthorSnapshot("USER", 30L, 4);
        cache.snapshot(5L, id -> {
            calls.incrementAndGet();
            return snapshot;
        });
        AuthorSnapshot second = cache.snapshot(5L, id -> {
            calls.incrementAndGet();
            return new AuthorSnapshot("ADMIN", 1L, 0);
        });

        assertThat(second).isEqualTo(snapshot);
        assertThat(calls).hasValue(1);
    }

    @Test
    void activeUserIdsNormalizesNamesIntoOneCacheEntry() {
        List<List<String>> requested = new ArrayList<>();
        Map<String, Long> first = cache.activeUserIds(List.of(" Bob ", "alice", "alice"), names -> {
            requested.add(new ArrayList<>(names));
            return Map.of("alice", 1L, "bob", 2L);
        });
        Map<String, Long> second = cache.activeUserIds(List.of("bob", "alice"), names -> {
            requested.add(new ArrayList<>(names));
            return Map.of();
        });

        assertThat(requested).hasSize(1);
        assertThat(requested.get(0)).containsExactly("alice", "bob");
        assertThat(first).isEqualTo(second).containsEntry("alice", 1L);
    }

    @Test
    void activeUserIdsUsesCollisionResistantKey() {
        Map<String, Long> first = cache.activeUserIds(List.of("0n"), names -> Map.of("0n", 1L));
        Map<String, Long> second = cache.activeUserIds(List.of("20"), names -> Map.of("20", 2L));

        assertThat(first).containsOnlyKeys("0n");
        assertThat(second).containsOnlyKeys("20").containsEntry("20", 2L);
    }

    @Test
    void evictUsernameIndexForcesReload() {
        AtomicInteger calls = new AtomicInteger();
        cache.activeUserIds(List.of("alice"), names -> {
            calls.incrementAndGet();
            return Map.of("alice", 1L);
        });
        cache.evictUsernameIndex();
        Map<String, Long> second = cache.activeUserIds(List.of("alice"), names -> {
            calls.incrementAndGet();
            return Map.of("alice", 2L);
        });

        assertThat(calls).hasValue(2);
        assertThat(second).containsEntry("alice", 2L);
    }

    @Test
    void evictAfterCommitEvictsWhenNoTransactionIsActive() {
        cache.briefs(List.of(1L), ids -> Map.of(1L, brief(1L)));
        cache.evictAfterCommit(1L);

        AtomicInteger calls = new AtomicInteger();
        cache.briefs(List.of(1L), ids -> {
            calls.incrementAndGet();
            return Map.of(1L, brief(1L));
        });

        assertThat(calls).hasValue(1);
    }

    @Test
    void evictForcesReloadOfProfileData() {
        cache.briefs(List.of(1L), ids -> Map.of(1L, brief(1L)));
        cache.evict(1L);

        AtomicInteger calls = new AtomicInteger();
        Collection<Long> result = cache.briefs(List.of(1L), ids -> {
            calls.incrementAndGet();
            return Map.of(1L, brief(1L));
        }).keySet();

        assertThat(result).containsExactly(1L);
        assertThat(calls).hasValue(1);
    }

    @Test
    void evictIgnoresNullUserId() {
        cache.evict(null);
    }
}

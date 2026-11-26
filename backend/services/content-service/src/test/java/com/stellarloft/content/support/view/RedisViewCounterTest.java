package com.stellarloft.content.support.view;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class RedisViewCounterTest {

    @Test
    @SuppressWarnings("unchecked")
    void incrementExecutesLuaWithTtlAndDirtySetMember() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);

        RedisViewCounter counter = new RedisViewCounter(redis);
        counter.incrementPost(1001L);

        verify(redis).execute(
                any(RedisScript.class),
                eq(List.of(ViewKeys.postCountKey(1001L), ViewKeys.DIRTY_POSTS)),
                eq(Long.toString(ViewKeys.COUNT_TTL.toMillis())),
                eq("1001"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimExecutesAtomicLuaWithReceiptAndLeaseKeys() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(setOps);
        when(setOps.members(ViewKeys.DIRTY_QUESTIONS)).thenReturn(Set.of("202", "bad-id", "303"));
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn("receipt-202|9", "");

        RedisViewCounter counter = new RedisViewCounter(redis);
        Map<Long, ViewCountDelta> claimed = counter.claimQuestionCounts(3);

        assertThat(claimed).containsOnlyKeys(202L);
        assertThat(claimed.get(202L)).isEqualTo(new ViewCountDelta(202L, 9L, "receipt-202"));
        verify(setOps).remove(ViewKeys.DIRTY_QUESTIONS, "bad-id");
        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.questionCountKey(202L), ViewKeys.questionReceiptKey(202L),
                        ViewKeys.questionLeaseKey(202L), ViewKeys.DIRTY_QUESTIONS)),
                anyString(), eq(Long.toString(ViewKeys.COUNT_TTL.toMillis())), eq("202"),
                anyString(), eq(Long.toString(ViewKeys.VIEW_LEASE.toMillis())));
        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.questionCountKey(303L), ViewKeys.questionReceiptKey(303L),
                        ViewKeys.questionLeaseKey(303L), ViewKeys.DIRTY_QUESTIONS)),
                anyString(), eq(Long.toString(ViewKeys.COUNT_TTL.toMillis())), eq("303"),
                anyString(), eq(Long.toString(ViewKeys.VIEW_LEASE.toMillis())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimSkipsMalformedReceiptWithoutLosingOtherMembers() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(setOps);
        when(setOps.members(ViewKeys.DIRTY_POSTS)).thenReturn(Set.of("7", "8"));
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn("missing-separator", "receipt-8|4");

        RedisViewCounter counter = new RedisViewCounter(redis);

        assertThat(counter.claimPostCounts(2)).containsExactly(Map.entry(8L,
                new ViewCountDelta(8L, 4L, "receipt-8")));
    }

    @Test
    void claimLuaDoesNotDeleteReceiptWhenCountKeyIsMissing() {
        String script = RedisViewCounter.CLAIM_LUA;
        int missingReceiptBranch = script.indexOf("if not receipt then");
        int missingCountBranch = script.indexOf("if count <= 0 then");

        assertThat(missingReceiptBranch).isPositive().isLessThan(missingCountBranch);
        assertThat(script.substring(missingReceiptBranch, missingCountBranch))
                .doesNotContain("DEL KEYS[2]");
        assertThat(script).doesNotContain("if not receipt or count <= 0 then");
    }

    @Test
    void claimLuaReusesValidReceiptAndDeltaAfterCountExpiry() {
        String replayBranch = RedisViewCounter.CLAIM_LUA.substring(RedisViewCounter.CLAIM_LUA
                .indexOf("-- A valid receipt stays replayable"));
        // 只看可执行行：注释里出现 "count key" 不代表脚本真的读了 count
        String code = replayBranch.lines()
                .filter(line -> !line.trim().startsWith("--"))
                .collect(java.util.stream.Collectors.joining("\n"));

        assertThat(code).contains("return receipt", "PEXPIRE", "KEYS[2]")
                .doesNotContain("count", "DEL", "SREM");
    }

    @Test
    void pendingUsesOnlyDirtySetCardinality() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(setOps);
        when(setOps.size(ViewKeys.DIRTY_POSTS)).thenReturn(3L);
        when(setOps.size(ViewKeys.DIRTY_QUESTIONS)).thenReturn(null);
        RedisViewCounter counter = new RedisViewCounter(redis);

        assertThat(counter.pendingPostCount()).isEqualTo(3L);
        assertThat(counter.pendingQuestionCount()).isZero();

        // 两个 gauge 各取一次 opsForSet，然后只做 SCARD，绝不去读 count key
        verify(redis, org.mockito.Mockito.times(2)).opsForSet();
        verify(setOps).size(ViewKeys.DIRTY_POSTS);
        verify(setOps).size(ViewKeys.DIRTY_QUESTIONS);
        verifyNoMoreInteractions(setOps, redis);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ackUsesReceiptTokenAndExactContentId() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);
        RedisViewCounter counter = new RedisViewCounter(redis);

        assertThat(counter.ackPost("receipt", 7L)).isTrue();

        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.postCountKey(7L), ViewKeys.postReceiptKey(7L),
                        ViewKeys.postLeaseKey(7L), ViewKeys.DIRTY_POSTS)),
                eq("receipt"), eq("7"), eq(Long.toString(ViewKeys.COUNT_TTL.toMillis())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void renewExtendsOnlyMatchingReceiptLease() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L, 0L);
        RedisViewCounter counter = new RedisViewCounter(redis);

        assertThat(counter.renewQuestion("receipt-q", 9L)).isTrue();
        assertThat(counter.renewQuestion("stale", 9L)).isFalse();

        verify(redis).execute(any(RedisScript.class), eq(List.of(ViewKeys.questionLeaseKey(9L))),
                eq("receipt-q"), anyString(), eq(Long.toString(ViewKeys.VIEW_LEASE.toMillis())));
        verify(redis).execute(any(RedisScript.class), eq(List.of(ViewKeys.questionLeaseKey(9L))),
                eq("stale"), anyString(), eq(Long.toString(ViewKeys.VIEW_LEASE.toMillis())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void failedAckIsRetriedInsteadOfReportedAsConfirmed() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(null);
        RedisViewCounter counter = new RedisViewCounter(redis);

        assertThat(counter.ackQuestion("receipt-q", 9L)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void discardRemovesCountReceiptLeaseAndDirtyMember() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisViewCounter counter = new RedisViewCounter(redis);

        counter.discardQuestion(9L);

        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.questionCountKey(9L), ViewKeys.questionReceiptKey(9L),
                        ViewKeys.questionLeaseKey(9L), ViewKeys.DIRTY_QUESTIONS)),
                eq("9"));
        verify(redis, never()).opsForSet();
    }
}

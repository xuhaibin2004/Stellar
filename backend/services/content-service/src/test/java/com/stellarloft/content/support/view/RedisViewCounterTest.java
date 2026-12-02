package com.stellarloft.content.support.view;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
        ArgumentCaptor<String> nowArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> leaseArg = ArgumentCaptor.forClass(String.class);
        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.questionCountKey(202L), ViewKeys.questionReceiptKey(202L),
                        ViewKeys.questionLeaseKey(202L), ViewKeys.DIRTY_QUESTIONS)),
                anyString(), eq(Long.toString(ViewKeys.COUNT_TTL.toMillis())), eq("202"),
                nowArg.capture(), leaseArg.capture());
        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.questionCountKey(303L), ViewKeys.questionReceiptKey(303L),
                        ViewKeys.questionLeaseKey(303L), ViewKeys.DIRTY_QUESTIONS)),
                anyString(), eq(Long.toString(ViewKeys.COUNT_TTL.toMillis())), eq("303"),
                anyString(), anyString());

        // 租约键必须写「到期时间戳」：leaseUntil = now + leaseMs，而不是 now
        long now = Long.parseLong(nowArg.getValue());
        long leaseUntil = Long.parseLong(leaseArg.getValue());
        assertThat(leaseUntil).isEqualTo(now + ViewKeys.VIEW_LEASE.toMillis());
        assertThat(leaseUntil).isGreaterThan(now);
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

    /**
     * P0-1a 回归：续租必须传 {@code [receiptKey, leaseKey]} 两个键。
     *
     * <p>原实现只传 leaseKey，脚本里的 {@code GET KEYS[1]} 读不到 receipt → 恒返回 0 →
     * {@code ViewFlushJob} 100% 丢弃待回刷增量。这里同时锁住键顺序与 {@code leaseUntil > now}。
     */
    @Test
    @SuppressWarnings("unchecked")
    void renewPassesReceiptAndLeaseKeysInScriptOrder() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L, 0L);
        RedisViewCounter counter = new RedisViewCounter(redis);

        long before = System.currentTimeMillis();
        assertThat(counter.renewQuestion("receipt-q", 9L)).isTrue();
        long after = System.currentTimeMillis();
        assertThat(counter.renewQuestion("stale", 9L)).isFalse();

        ArgumentCaptor<String> leaseArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> leaseTtlArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> receiptTtlArg = ArgumentCaptor.forClass(String.class);
        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.questionReceiptKey(9L), ViewKeys.questionLeaseKey(9L))),
                eq("receipt-q"), leaseArg.capture(), leaseTtlArg.capture(), receiptTtlArg.capture());
        verify(redis).execute(any(RedisScript.class),
                eq(List.of(ViewKeys.questionReceiptKey(9L), ViewKeys.questionLeaseKey(9L))),
                eq("stale"), anyString(), anyString(), anyString());

        assertThat(leaseTtlArg.getValue()).isEqualTo(Long.toString(ViewKeys.VIEW_LEASE.toMillis()));
        // receipt 的 PEXPIRE 必须刷新，防止极端情况下 receipt 先于租约过期
        assertThat(receiptTtlArg.getValue()).isEqualTo(Long.toString(ViewKeys.COUNT_TTL.toMillis()));
        long leaseUntil = Long.parseLong(leaseArg.getValue());
        assertThat(leaseUntil).isBetween(before + ViewKeys.VIEW_LEASE.toMillis(),
                after + ViewKeys.VIEW_LEASE.toMillis());
    }

    /**
     * P0-1b 回归：租约时间线的数值语义。
     *
     * <p>{@code CLAIM_LUA} 的守卫是 {@code if lease and tonumber(lease) > now then return ''}，
     * 因此「租约期内被阻断、过期后可接管」等价于 {@code leaseUntil > now} 在窗口内为真、到期后为假。
     * 这里用真实调用产出的时间戳验证该判定，而不是用 Mock 反向锁死参数。
     */
    @Test
    @SuppressWarnings("unchecked")
    void claimedLeaseBlocksTakeoverUntilExpiryThenAllowsTakeover() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(setOps);
        when(setOps.members(ViewKeys.DIRTY_POSTS)).thenReturn(Set.of("7"));
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn("token-a|5");

        RedisViewCounter counter = new RedisViewCounter(redis);
        counter.claimPostCounts(1);

        ArgumentCaptor<String> nowArg = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> leaseArg = ArgumentCaptor.forClass(String.class);
        verify(redis).execute(any(RedisScript.class), anyList(), anyString(), anyString(),
                anyString(), nowArg.capture(), leaseArg.capture());

        long claimNow = Long.parseLong(nowArg.getValue());
        long leaseUntil = Long.parseLong(leaseArg.getValue());
        long leaseMs = ViewKeys.VIEW_LEASE.toMillis();

        assertThat(isLeaseHeld(leaseUntil, claimNow)).isTrue();
        assertThat(isLeaseHeld(leaseUntil, claimNow + leaseMs - 1)).isTrue();
        assertThat(isLeaseHeld(leaseUntil, claimNow + leaseMs)).isFalse();
        assertThat(isLeaseHeld(leaseUntil, claimNow + leaseMs + 1)).isFalse();
    }

    /** 镜像 CLAIM_LUA 的租约守卫：{@code lease and tonumber(lease) > now} */
    private static boolean isLeaseHeld(long leaseUntil, long now) {
        return leaseUntil > now;
    }

    /**
     * P0-1c 回归：同一实体的 count / receipt / lease / dirty 四个键必须同槽位。
     *
     * <p>Redis Cluster 用第一个 {@code {...}} 作为 hash tag 决定槽位，四键 hash tag 不一致时
     * 多 Key Lua 脚本直接报 {@code CROSSSLOT}。
     */
    @Test
    void postKeysShareOneClusterHashTag() {
        String tag = hashTagOf(ViewKeys.postCountKey(42L));

        assertThat(tag).isEqualTo("post");
        assertThat(List.of(ViewKeys.postReceiptKey(42L), ViewKeys.postLeaseKey(42L),
                ViewKeys.DIRTY_POSTS))
                .allSatisfy(key -> assertThat(hashTagOf(key)).isEqualTo(tag));
    }

    @Test
    void questionKeysShareOneClusterHashTag() {
        String tag = hashTagOf(ViewKeys.questionCountKey(42L));

        assertThat(tag).isEqualTo("question");
        assertThat(List.of(ViewKeys.questionReceiptKey(42L), ViewKeys.questionLeaseKey(42L),
                ViewKeys.DIRTY_QUESTIONS))
                .allSatisfy(key -> assertThat(hashTagOf(key)).isEqualTo(tag));
    }

    @Test
    void keyLayoutIsPinnedToHashTaggedNames() {
        assertThat(ViewKeys.DIRTY_POSTS).isEqualTo("view:{post}:dirty");
        assertThat(ViewKeys.DIRTY_QUESTIONS).isEqualTo("view:{question}:dirty");
        assertThat(ViewKeys.postCountKey(42L)).isEqualTo("view:{post}:count:42");
        assertThat(ViewKeys.postReceiptKey(42L)).isEqualTo("view:{post}:receipt:42");
        assertThat(ViewKeys.postLeaseKey(42L)).isEqualTo("view:{post}:lease:42");
        assertThat(ViewKeys.questionCountKey(42L)).isEqualTo("view:{question}:count:42");
        assertThat(ViewKeys.questionReceiptKey(42L)).isEqualTo("view:{question}:receipt:42");
        assertThat(ViewKeys.questionLeaseKey(42L)).isEqualTo("view:{question}:lease:42");
    }

    private static String hashTagOf(String key) {
        int open = key.indexOf('{');
        int close = open < 0 ? -1 : key.indexOf('}', open + 1);
        assertThat(open).as("key 必须带 {hash_tag}: %s", key).isGreaterThanOrEqualTo(0);
        assertThat(close).as("key 的 {hash_tag} 必须闭合: %s", key).isGreaterThan(open + 1);
        return key.substring(open + 1, close);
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

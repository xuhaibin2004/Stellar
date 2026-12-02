package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.BlockDirection;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.cache.BlockCache;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserBlock;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.identity.map.UserBlockMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.vo.BlockedUserItem;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link BlockServiceImpl} 单测：查询批量、拉黑锁序与双向自动取关、幂等、参数与存在性校验。
 */
class BlockServiceImplTest {

    private UserBlockMapper userBlockMapper;
    private UserFollowMapper userFollowMapper;
    private UserMapper userMapper;
    private UserSnapshotCache userSnapshotCache;
    private BlockCache blockCache;
    private BlockPrimaryReader blockPrimaryReader;
    private ApplicationEventPublisher eventPublisher;
    private BlockServiceImpl service;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        userBlockMapper = mock(UserBlockMapper.class);
        userFollowMapper = mock(UserFollowMapper.class);
        userMapper = mock(UserMapper.class);
        userSnapshotCache = mock(UserSnapshotCache.class);
        blockCache = mock(BlockCache.class);
        blockPrimaryReader = mock(BlockPrimaryReader.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        service = new BlockServiceImpl(userBlockMapper, userFollowMapper, userMapper,
                userSnapshotCache, blockCache, blockPrimaryReader, eventPublisher);
        meterRegistry = new SimpleMeterRegistry();
        Metrics.addRegistry(meterRegistry);
    }

    @AfterEach
    void tearDown() {
        Metrics.removeRegistry(meterRegistry);
        meterRegistry.close();
    }

    // ===== findBlockedPairs =====

    @Test
    void lowCardinalityPairsReuseBlockCachePerBlocker() {
        when(blockCache.out(eq(1L), any())).thenReturn(List.of(2L));
        when(blockCache.out(eq(3L), any())).thenReturn(List.of());

        Set<BlockPair> result = service.findBlockedPairs(Arrays.asList(
                new BlockPair(1L, 2L), new BlockPair(3L, 4L), new BlockPair(1L, 2L), null));

        assertThat(result).containsExactly(new BlockPair(1L, 2L));
        // 同一 blocker 的多个 Pair 只读一次缓存
        verify(blockCache).out(eq(1L), any());
        verify(blockCache).out(eq(3L), any());
        verifyNoInteractions(blockPrimaryReader);
    }

    @Test
    void emptyBatchDoesNotQueryDatabase() {
        assertThat(service.findBlockedPairs(List.of())).isEmpty();
        verifyNoInteractions(userBlockMapper, blockCache, blockPrimaryReader);
    }

    @Test
    void highCardinalityPairsUsePrimaryReaderSlices() {
        // 250 个不同 blocker → 100 / 100 / 50 三片
        List<BlockPair> pairs = new ArrayList<>();
        for (long i = 1; i <= 250; i++) {
            pairs.add(new BlockPair(i, i + 1000));
        }
        when(blockPrimaryReader.queryPairBatch(any()))
                .thenReturn(Set.of(new BlockPair(1L, 1001L)))
                .thenReturn(Set.of(new BlockPair(101L, 1101L)))
                .thenReturn(Set.of());

        Set<BlockPair> result = service.findBlockedPairs(pairs);

        assertThat(result).containsExactlyInAnyOrder(new BlockPair(1L, 1001L), new BlockPair(101L, 1101L));
        verify(blockPrimaryReader, times(3)).queryPairBatch(any());
        verifyNoInteractions(blockCache);
    }

    @Test
    void batchOfExactlyOneHundredStaysInOneQuery() {
        List<BlockPair> pairs = new ArrayList<>();
        for (long i = 1; i <= 100; i++) {
            pairs.add(new BlockPair(i, i + 1000));
        }
        when(blockPrimaryReader.queryPairBatch(any())).thenReturn(Set.of());

        assertThat(service.findBlockedPairs(pairs)).isEmpty();

        verify(blockPrimaryReader, times(1)).queryPairBatch(any());
    }

    // ===== pageBlocked =====

    @Test
    void pageBlockedBatchLoadsUsersAndKeepsPageOrder() {
        LocalDateTime firstBlockedAt = LocalDateTime.of(2026, 11, 27, 10, 0);
        LocalDateTime secondBlockedAt = firstBlockedAt.minusHours(1);
        Page<UserBlock> page = new Page<>(2, 20);
        page.setTotal(42);
        page.setRecords(List.of(
                blockedRelation(100L, 7L, 2L, firstBlockedAt),
                blockedRelation(99L, 7L, 3L, secondBlockedAt)));
        when(userMapper.selectById(7L)).thenReturn(activeUser(7L));
        when(userBlockMapper.selectPage(any(), any())).thenReturn(page);
        when(userMapper.selectBatchIds(List.of(2L, 3L))).thenReturn(List.of(
                publicUser(3L, "nick3", "/avatar3.png", "bio3"),
                publicUser(2L, "nick2", "/avatar2.png", "bio2")));

        PageResult<BlockedUserItem> result = service.pageBlocked(7L, 2, 20);

        assertThat(result.total()).isEqualTo(42);
        assertThat(result.page()).isEqualTo(2);
        assertThat(result.pageSize()).isEqualTo(20);
        assertThat(result.list())
                .extracting(BlockedUserItem::id, BlockedUserItem::nickname,
                        BlockedUserItem::avatarUrl, BlockedUserItem::bio, BlockedUserItem::blockedAt)
                .containsExactly(
                        tuple(2L, "nick2", "/avatar2.png", "bio2", firstBlockedAt),
                        tuple(3L, "nick3", "/avatar3.png", "bio3", secondBlockedAt));
        verify(userMapper).selectBatchIds(List.of(2L, 3L));
        verify(userMapper, times(1)).selectById(7L);
        verify(userMapper, never()).selectById(2L);
        verify(userMapper, never()).selectById(3L);
    }

    @Test
    void pageBlockedEmptyPageSkipsBatchUserLookup() {
        Page<UserBlock> page = new Page<>(1, 10);
        page.setTotal(0);
        page.setRecords(List.of());
        when(userMapper.selectById(7L)).thenReturn(activeUser(7L));
        when(userBlockMapper.selectPage(any(), any())).thenReturn(page);

        PageResult<BlockedUserItem> result = service.pageBlocked(7L, 1, 10);

        assertThat(result.list()).isEmpty();
        assertThat(result.total()).isZero();
        assertThat(result.page()).isEqualTo(1);
        assertThat(result.pageSize()).isEqualTo(10);
        verify(userMapper, never()).selectBatchIds(any());
    }

    @Test
    void pageBlockedSkipsRelationWhenBlockedUserIsMissing() {
        LocalDateTime blockedAt = LocalDateTime.of(2026, 11, 27, 10, 0);
        Page<UserBlock> page = new Page<>(1, 10);
        page.setTotal(2);
        page.setRecords(List.of(
                blockedRelation(100L, 7L, 2L, blockedAt),
                blockedRelation(99L, 7L, 3L, blockedAt.minusMinutes(1))));
        when(userMapper.selectById(7L)).thenReturn(activeUser(7L));
        when(userBlockMapper.selectPage(any(), any())).thenReturn(page);
        when(userMapper.selectBatchIds(List.of(2L, 3L))).thenReturn(List.of(
                publicUser(2L, "nick2", "/avatar2.png", "bio2")));

        PageResult<BlockedUserItem> result = service.pageBlocked(7L, 1, 10);

        assertThat(result.list())
                .extracting(BlockedUserItem::id, BlockedUserItem::nickname)
                .containsExactly(tuple(2L, "nick2"));
        assertThat(result.total()).isEqualTo(2);
    }

    @Test
    void pageBlockedRejectsMissingOrNullUser() {
        when(userMapper.selectById(7L)).thenReturn(null);

        assertThatThrownBy(() -> service.pageBlocked(7L, 1, 10))
                .isInstanceOf(BizException.class)
                .hasMessage("用户不存在")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> service.pageBlocked(null, 1, 10))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));

        verify(userBlockMapper, never()).selectPage(any(), any());
        verify(userMapper, never()).selectBatchIds(any());
    }

    // ===== block：锁序与自动取关 =====

    @Test
    void blockLocksUsersInAscendingIdOrderBeforeTouchingFollowRows() {
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(0L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of(
                relation(9L, 3L), relation(3L, 9L)));

        service.block(9L, 3L);

        // 锁序：必须先按 ID 升序锁 t_user，再当前读 t_user_follow
        InOrder order = inOrder(userMapper, userFollowMapper, userBlockMapper);
        order.verify(userMapper).selectByIdForUpdate(3L);
        order.verify(userMapper).selectByIdForUpdate(9L);
        order.verify(userFollowMapper).selectPairForUpdate(9L, 3L);
        order.verify(userBlockMapper).insert(any(UserBlock.class));
    }

    @Test
    void blockRemovesBothFollowDirectionsAndDecrementsAllFourCounters() {
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(0L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of(
                relation(9L, 3L), relation(3L, 9L)));

        service.block(9L, 3L);

        // 9 -> 3：3 的粉丝 -1、9 的关注 -1；3 -> 9：9 的粉丝 -1、3 的关注 -1
        verify(userMapper).adjustFollowerCount(3L, -1);
        verify(userMapper).adjustFollowingCount(9L, -1);
        verify(userMapper).adjustFollowerCount(9L, -1);
        verify(userMapper).adjustFollowingCount(3L, -1);
        verify(userFollowMapper).delete(any());
        verify(userSnapshotCache).evictAfterCommit(9L);
        verify(userSnapshotCache).evictAfterCommit(3L);
    }

    @Test
    void blockWithoutExistingFollowsSkipsCountersAndCacheEviction() {
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(0L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of());

        service.block(9L, 3L);

        verify(userMapper, never()).adjustFollowerCount(anyLong(), any(Integer.class));
        verify(userFollowMapper, never()).delete(any());
        verifyNoInteractions(userSnapshotCache);
        verify(userBlockMapper).insert(any(UserBlock.class));
    }

    @Test
    void newBlockPublishesUserBlockedEvent() {
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(0L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of());

        service.block(9L, 3L);

        verify(eventPublisher).publishEvent(new UserBlockedEvent(9L, 3L));
    }

    @Test
    void concurrentDuplicateKeyDoesNotPublishUserBlockedEvent() {
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(0L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of());
        when(userBlockMapper.insert(any(UserBlock.class)))
                .thenThrow(new DuplicateKeyException("uk_blocker_blocked"));

        service.block(9L, 3L);

        verifyNoInteractions(eventPublisher);
        verify(blockCache).evictPairAfterCommit(9L, 3L);
        assertThat(operation("block", "duplicate_race")).isEqualTo(1.0);
    }

    @Test
    void newBlockRecordsCreatedOperation() {
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(0L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of());

        service.block(9L, 3L);

        assertThat(operation("block", "created")).isEqualTo(1.0);
    }

    @Test
    void repeatedBlockIsIdempotentButStillCleansLeftoverFollows() {
        // 历史脏数据：已拉黑却仍互关。重复拉黑必须顺带把关注关系清掉，且不重复插行
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(1L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of(relation(9L, 3L)));

        service.block(9L, 3L);

        verify(userFollowMapper).delete(any());
        verify(userMapper).adjustFollowerCount(3L, -1);
        verify(userMapper).adjustFollowingCount(9L, -1);
        verify(userBlockMapper, never()).insert(any(UserBlock.class));
        verifyNoInteractions(eventPublisher);
        assertThat(operation("block", "idempotent")).isEqualTo(1.0);
    }

    @Test
    void repeatedBlockWithNoLeftoverFollowsDoesNothingButQuery() {
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(1L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of());

        service.block(9L, 3L);

        verify(userBlockMapper, never()).insert(any(UserBlock.class));
        verify(userFollowMapper, never()).delete(any());
        verifyNoInteractions(userSnapshotCache);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void blockRejectsSelf() {
        assertThatThrownBy(() -> service.block(5L, 5L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verifyNoInteractions(userMapper, userBlockMapper, userFollowMapper);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void blockReturnsNotFoundWhenTargetUserMissing() {
        // 目标已注销：锁定读天然过滤 deleted = 0，返回 null
        when(userMapper.selectByIdForUpdate(3L)).thenReturn(null);
        when(userMapper.selectByIdForUpdate(9L)).thenReturn(activeUser(9L));

        assertThatThrownBy(() -> service.block(9L, 3L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(userBlockMapper, never()).insert(any(UserBlock.class));
        verifyNoInteractions(userFollowMapper);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void blockReturnsNotFoundWhenBlockerIsGone() {
        // 发起方并发注销：加锁后锁定读返回 null（deleted = 0）。只校验目标会写出孤儿 t_user_block 行，
        // 因此必须与 FollowServiceImpl.follow 一样双向校验存在性
        when(userMapper.selectByIdForUpdate(3L)).thenReturn(activeUser(3L));
        when(userMapper.selectByIdForUpdate(9L)).thenReturn(null);

        assertThatThrownBy(() -> service.block(9L, 3L))
                .isInstanceOf(BizException.class)
                .hasMessage("用户不存在")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(userBlockMapper, never()).insert(any(UserBlock.class));
        verifyNoInteractions(userFollowMapper);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void blockRejectsNullIds() {
        assertThatThrownBy(() -> service.block(null, 3L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.block(9L, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        verifyNoInteractions(userMapper, userBlockMapper, userFollowMapper);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void unblockRejectsNullIds() {
        assertThatThrownBy(() -> service.unblock(null, 3L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> service.unblock(9L, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        verifyNoInteractions(userBlockMapper);
    }

    @Test
    void unblockIsIdempotentAndDoesNotRestoreFollows() {
        when(userBlockMapper.delete(any())).thenReturn(0);

        service.unblock(9L, 3L);

        verify(userBlockMapper).delete(any());
        // 解除拉黑刻意不恢复关注关系：那需要用户重新关注
        verifyNoInteractions(userFollowMapper, userSnapshotCache);
    }

    @Test
    void unblockRecordsDeletedAndNoopOperations() {
        when(userBlockMapper.delete(any())).thenReturn(1, 0);

        service.unblock(9L, 3L);
        service.unblock(9L, 3L);

        assertThat(operation("unblock", "deleted")).isEqualTo(1.0);
        assertThat(operation("unblock", "noop")).isEqualTo(1.0);
    }

    // ===== 上限与缓存 =====

    @Test
    void blockRejectsWhenLimitReached() {
        stubUsers(3L, 9L);
        // 第一次是 alreadyBlocked（false），第二次是已屏蔽数量（达到上限）
        when(userBlockMapper.selectCount(any())).thenReturn(0L, (long) UserBlock.MAX_BLOCKED);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.block(9L, 3L))
                .isInstanceOf(BizException.class)
                .hasMessage("最多屏蔽 " + UserBlock.MAX_BLOCKED + " 人")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        verify(userBlockMapper, never()).insert(any(UserBlock.class));
        verifyNoInteractions(blockCache);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void repeatedBlockIgnoresLimitAndDoesNotInsert() {
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(1L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of());

        // 已拉黑时直接幂等返回，不会因为达到上限而报错
        service.block(9L, 3L);

        verify(userBlockMapper, never()).insert(any(UserBlock.class));
    }

    @Test
    void blockEvictsBothDirectionCachesAfterCommit() {
        stubUsers(3L, 9L);
        when(userBlockMapper.selectCount(any())).thenReturn(0L);
        when(userFollowMapper.selectPairForUpdate(9L, 3L)).thenReturn(List.of());

        service.block(9L, 3L);

        verify(blockCache).evictPairAfterCommit(9L, 3L);
    }

    @Test
    void unblockEvictsBothDirectionCachesWhenRowDeleted() {
        when(userBlockMapper.delete(any())).thenReturn(1);

        service.unblock(9L, 3L);

        verify(blockCache).evictPairAfterCommit(9L, 3L);
    }

    @Test
    void isBlockedReadsOutCache() {
        when(blockCache.out(eq(1L), any())).thenReturn(List.of(2L));

        assertThat(service.isBlocked(1L, 2L)).isTrue();
        assertThat(service.isBlocked(1L, 3L)).isFalse();
        assertThat(service.isBlocked(null, 3L)).isFalse();
        assertThat(service.isBlocked(1L, null)).isFalse();
    }

    @Test
    void checkDirectionCoversAllFourStates() {
        when(blockCache.out(eq(1L), any())).thenReturn(List.of(2L));
        when(blockCache.out(eq(2L), any())).thenReturn(List.of());
        assertThat(service.checkDirection(1L, 2L)).isEqualTo(BlockDirection.BLOCKED_BY_ACTOR);

        when(blockCache.out(eq(1L), any())).thenReturn(List.of());
        when(blockCache.out(eq(2L), any())).thenReturn(List.of(1L));
        assertThat(service.checkDirection(1L, 2L)).isEqualTo(BlockDirection.BLOCKED_BY_TARGET);

        when(blockCache.out(eq(1L), any())).thenReturn(List.of(2L));
        when(blockCache.out(eq(2L), any())).thenReturn(List.of(1L));
        assertThat(service.checkDirection(1L, 2L)).isEqualTo(BlockDirection.MUTUAL);

        when(blockCache.out(eq(1L), any())).thenReturn(List.of());
        when(blockCache.out(eq(2L), any())).thenReturn(List.of());
        assertThat(service.checkDirection(1L, 2L)).isEqualTo(BlockDirection.NONE);
        assertThat(service.checkDirection(1L, 1L)).isEqualTo(BlockDirection.NONE);
        assertThat(service.checkDirection(null, 2L)).isEqualTo(BlockDirection.NONE);
    }

    @Test
    void listBlockedRelationIdsMergesOutFirstAndRespectsLimit() {
        when(blockCache.out(eq(1L), any())).thenReturn(List.of(2L, 3L));
        when(blockCache.in(eq(1L), any())).thenReturn(List.of(3L, 4L));

        assertThat(service.listBlockedRelationIds(1L, 3)).containsExactly(2L, 3L, 4L);
        assertThat(service.listBlockedRelationIds(1L, 2)).containsExactly(2L, 3L);
        assertThat(service.listBlockedRelationIds(1L, 10)).containsExactly(2L, 3L, 4L);
    }

    @Test
    void listBlockedRelationIdsShortCircuitsForGuestOrNonPositiveLimit() {
        assertThat(service.listBlockedRelationIds(null, 10)).isEmpty();
        assertThat(service.listBlockedRelationIds(1L, 0)).isEmpty();
        assertThat(service.listBlockedRelationIds(1L, -1)).isEmpty();

        verifyNoInteractions(blockCache, blockPrimaryReader);
    }

    // ===== 辅助 =====

    private void stubUsers(Long lowId, Long highId) {
        when(userMapper.selectByIdForUpdate(lowId)).thenReturn(activeUser(lowId));
        when(userMapper.selectByIdForUpdate(highId)).thenReturn(activeUser(highId));
    }

    private static User activeUser(Long id) {
        User user = new User();
        user.setId(id);
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }

    private static UserFollow relation(Long followerId, Long followeeId) {
        UserFollow relation = new UserFollow();
        relation.setFollowerId(followerId);
        relation.setFolloweeId(followeeId);
        return relation;
    }

    private static UserBlock blockedRelation(Long id, Long blockerId, Long blockedId, LocalDateTime createdAt) {
        UserBlock relation = new UserBlock();
        relation.setId(id);
        relation.setBlockerId(blockerId);
        relation.setBlockedId(blockedId);
        relation.setCreatedAt(createdAt);
        return relation;
    }

    private static User publicUser(Long id, String nickname, String avatarUrl, String bio) {
        User user = new User();
        user.setId(id);
        user.setNickname(nickname);
        user.setAvatarUrl(avatarUrl);
        user.setBio(bio);
        return user;
    }

    private double operation(String action, String result) {
        return meterRegistry.get("stellar.block.operations")
                .tag("action", action)
                .tag("result", result)
                .counter()
                .count();
    }
}

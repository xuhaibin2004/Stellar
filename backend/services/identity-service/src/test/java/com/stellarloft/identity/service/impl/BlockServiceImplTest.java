package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserBlock;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.map.UserBlockMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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
    private BlockServiceImpl service;

    @BeforeEach
    void setUp() {
        userBlockMapper = mock(UserBlockMapper.class);
        userFollowMapper = mock(UserFollowMapper.class);
        userMapper = mock(UserMapper.class);
        userSnapshotCache = mock(UserSnapshotCache.class);
        service = new BlockServiceImpl(userBlockMapper, userFollowMapper, userMapper, userSnapshotCache);
    }

    // ===== findBlockedPairs =====

    @Test
    @SuppressWarnings("unchecked")
    void findsAllRequestedPairsInOneQuery() {
        List<UserBlock> rows = new ArrayList<>();
        rows.add(blockRow(1L, 2L));
        when(userBlockMapper.selectList(any(Wrapper.class))).thenReturn(rows);

        Set<BlockPair> result = service.findBlockedPairs(Arrays.asList(
                new BlockPair(1L, 2L), new BlockPair(3L, 4L), new BlockPair(1L, 2L), null));

        assertThat(result).containsExactly(new BlockPair(1L, 2L));
        ArgumentCaptor<Wrapper<UserBlock>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userBlockMapper).selectList(captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("OR", "blocker_id", "blocked_id");
    }

    @Test
    void emptyBatchDoesNotQueryDatabase() {
        assertThat(service.findBlockedPairs(List.of())).isEmpty();
        verifyNoInteractions(userBlockMapper);
    }

    @Test
    @SuppressWarnings("unchecked")
    void hugeBatchIsSlicedAndResultsMerged() {
        // 250 对 → 100 / 100 / 50 三片：单条 OR 链过长时优化器会放弃唯一索引点查
        List<BlockPair> pairs = new ArrayList<>();
        for (long i = 1; i <= 250; i++) {
            pairs.add(new BlockPair(i, i + 1000));
        }
        when(userBlockMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(blockRow(1L, 1001L)))
                .thenReturn(List.of(blockRow(101L, 1101L)))
                .thenReturn(List.of());

        Set<BlockPair> result = service.findBlockedPairs(pairs);

        // 三片的返回必须合并，而不是只取最后一片
        assertThat(result).containsExactlyInAnyOrder(new BlockPair(1L, 1001L), new BlockPair(101L, 1101L));
        verify(userBlockMapper, times(3)).selectList(any(Wrapper.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchOfExactlyOneHundredStaysInOneQuery() {
        List<BlockPair> pairs = new ArrayList<>();
        for (long i = 1; i <= 100; i++) {
            pairs.add(new BlockPair(i, i + 1000));
        }
        when(userBlockMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

        assertThat(service.findBlockedPairs(pairs)).isEmpty();

        verify(userBlockMapper, times(1)).selectList(any(Wrapper.class));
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
    }

    @Test
    void blockRejectsSelf() {
        assertThatThrownBy(() -> service.block(5L, 5L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verifyNoInteractions(userMapper, userBlockMapper, userFollowMapper);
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

    private static UserBlock blockRow(Long blockerId, Long blockedId) {
        UserBlock row = new UserBlock();
        row.setBlockerId(blockerId);
        row.setBlockedId(blockedId);
        return row;
    }

    private static UserFollow relation(Long followerId, Long followeeId) {
        UserFollow relation = new UserFollow();
        relation.setFollowerId(followerId);
        relation.setFolloweeId(followeeId);
        return relation;
    }
}

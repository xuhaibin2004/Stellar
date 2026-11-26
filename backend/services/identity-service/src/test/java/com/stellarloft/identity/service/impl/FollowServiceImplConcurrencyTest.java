package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.entity.User;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.vo.FollowResultResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FollowServiceImplConcurrencyTest {

    private UserFollowMapper userFollowMapper;
    private UserMapper userMapper;
    private UserSnapshotCache userSnapshotCache;
    private FollowServiceImpl service;

    @BeforeEach
    void setUp() {
        userFollowMapper = mock(UserFollowMapper.class);
        userMapper = mock(UserMapper.class);
        userSnapshotCache = mock(UserSnapshotCache.class);
        BlockService blockService = mock(BlockService.class);
        when(blockService.findBlockedPairs(any())).thenReturn(Set.of());
        service = new FollowServiceImpl(
                userFollowMapper,
                userMapper,
                mock(UserService.class),
                blockService,
                mock(ApplicationEventPublisher.class),
                userSnapshotCache);
    }

    @Test
    void followLocksBothUsersInAscendingIdOrderBeforeCountingQuota() {
        User follower = activeUser(10L, 0);
        User followee = activeUser(5L, 0);
        when(userMapper.selectByIdForUpdate(5L)).thenReturn(followee);
        when(userMapper.selectByIdForUpdate(10L)).thenReturn(follower);
        when(userFollowMapper.selectCount(any())).thenReturn(0L);
        when(userMapper.selectById(5L)).thenReturn(followee);

        FollowResultResponse response = service.follow(10L, 5L);

        assertThat(response.followed()).isTrue();
        InOrder order = inOrder(userMapper);
        order.verify(userMapper).selectByIdForUpdate(5L);
        order.verify(userMapper).selectByIdForUpdate(10L);
        verify(userMapper).adjustFollowerCount(5L, 1);
        verify(userMapper).adjustFollowingCount(10L, 1);
        verify(userSnapshotCache).evictAfterCommit(10L);
        verify(userSnapshotCache).evictAfterCommit(5L);
    }

    @Test
    void unfollowStillReleasesQuotaWhenFolloweeWasDeleted() {
        when(userMapper.selectByIdForUpdate(5L)).thenReturn(activeUser(5L, 1));
        when(userMapper.selectByIdForUpdate(99L)).thenReturn(null);
        when(userFollowMapper.delete(any())).thenReturn(1);

        FollowResultResponse response = service.unfollow(5L, 99L);

        assertThat(response.followed()).isFalse();
        assertThat(response.followerCount()).isZero();
        verify(userMapper).adjustFollowingCount(5L, -1);
        verify(userMapper, never()).adjustFollowerCount(99L, -1);
        verify(userSnapshotCache).evictAfterCommit(5L);
        verify(userSnapshotCache, never()).evictAfterCommit(99L);
    }

    private static User activeUser(Long id, int followingCount) {
        User user = new User();
        user.setId(id);
        user.setStatus(User.STATUS_ACTIVE);
        user.setFollowingCount(followingCount);
        user.setFollowerCount(0);
        return user;
    }
}

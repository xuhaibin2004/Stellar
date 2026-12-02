package com.stellarloft.identity.service;

import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FollowCleanupParticipantConcurrencyTest {

    @Test
    void cleanupLocksAllInvolvedUsersInAscendingOrderBeforeDeletingRelations() {
        UserFollowMapper followMapper = mock(UserFollowMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        UserSnapshotCache cache = mock(UserSnapshotCache.class);
        UserFollow first = relation(10L, 5L);
        UserFollow second = relation(10L, 99L);
        when(followMapper.selectList(any())).thenReturn(List.of(first, second));
        when(followMapper.selectByUserForUpdate(10L)).thenReturn(List.of(first, second));
        when(userMapper.selectByIdForUpdate(5L)).thenReturn(activeUser(5L));
        when(userMapper.selectByIdForUpdate(10L)).thenReturn(activeUser(10L));
        when(userMapper.selectByIdForUpdate(99L)).thenReturn(activeUser(99L));

        new FollowCleanupParticipant(followMapper, userMapper, cache).deleteUserData(10L);

        InOrder order = inOrder(userMapper);
        order.verify(userMapper).selectByIdForUpdate(5L);
        order.verify(userMapper).selectByIdForUpdate(10L);
        order.verify(userMapper).selectByIdForUpdate(99L);
        verify(userMapper).decrementFollowerCount(5L);
        verify(userMapper).decrementFollowerCount(99L);
        verify(followMapper).delete(any());
        verify(cache).evictAfterCommit(5L);
        verify(cache).evictAfterCommit(10L);
        verify(cache).evictAfterCommit(99L);
    }

    @Test
    void concurrentNewFollowDiscoveredUnderLockIsAlsoEvicted() {
        UserFollowMapper followMapper = mock(UserFollowMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        UserSnapshotCache cache = mock(UserSnapshotCache.class);
        // 初始快照为空：这条关系是在加锁前一刻由并发请求写入的
        when(followMapper.selectList(any())).thenReturn(List.of());
        when(followMapper.selectByUserForUpdate(10L)).thenReturn(List.of(relation(20L, 10L)));
        when(userMapper.selectByIdForUpdate(10L)).thenReturn(activeUser(10L));

        new FollowCleanupParticipant(followMapper, userMapper, cache).deleteUserData(10L);

        // 20 关注了被注销用户 → following_count -1，且 20 的快照缓存必须一并驱逐
        verify(userMapper).decrementFollowingCount(20L);
        verify(cache).evictAfterCommit(20L);
        verify(cache).evictAfterCommit(10L);
    }

    private static UserFollow relation(Long followerId, Long followeeId) {        UserFollow relation = new UserFollow();
        relation.setFollowerId(followerId);
        relation.setFolloweeId(followeeId);
        return relation;
    }

    private static User activeUser(Long id) {
        User user = new User();
        user.setId(id);
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }
}

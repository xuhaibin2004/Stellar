package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 关注链路的双向拉黑拦截：四象限、错误码、以及「命中即不写关注行 / 不增计数 / 不发徽章」。
 */
class FollowServiceImplBlockGuardTest {

    private static final long FOLLOWER = 10L;
    private static final long FOLLOWEE = 5L;

    private UserFollowMapper userFollowMapper;
    private UserMapper userMapper;
    private BlockService blockService;
    private UserSnapshotCache userSnapshotCache;
    private ApplicationEventPublisher eventPublisher;
    private FollowServiceImpl service;

    @BeforeEach
    void setUp() {
        userFollowMapper = mock(UserFollowMapper.class);
        userMapper = mock(UserMapper.class);
        blockService = mock(BlockService.class);
        userSnapshotCache = mock(UserSnapshotCache.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        service = new FollowServiceImpl(userFollowMapper, userMapper, mock(UserService.class),
                blockService, eventPublisher, userSnapshotCache);
        when(userMapper.selectByIdForUpdate(FOLLOWEE)).thenReturn(activeUser(FOLLOWEE));
        when(userMapper.selectByIdForUpdate(FOLLOWER)).thenReturn(activeUser(FOLLOWER));
        when(userMapper.selectById(FOLLOWEE)).thenReturn(activeUser(FOLLOWEE));
        when(userFollowMapper.selectCount(any())).thenReturn(0L);
        when(blockService.findBlockedPairs(any())).thenReturn(Set.of());
    }

    @ParameterizedTest
    @CsvSource({
            // followerBlocks, followeeBlocks, expectedMessage
            "false, false, ''",
            "true,  false, '你已拉黑对方，请先解除'",
            "false, true,  '对方已限制你的关注'",
            "true,  true,  '对方已限制你的关注'"
    })
    void rejectsFollowWhenEitherDirectionIsBlocked(boolean followerBlocks, boolean followeeBlocks,
                                                   String expectedMessage) {
        Set<BlockPair> blocks = new java.util.HashSet<>();
        if (followerBlocks) {
            blocks.add(new BlockPair(FOLLOWER, FOLLOWEE));
        }
        if (followeeBlocks) {
            blocks.add(new BlockPair(FOLLOWEE, FOLLOWER));
        }
        when(blockService.findBlockedPairs(any())).thenReturn(blocks);

        if (expectedMessage.isEmpty()) {
            assertThat(service.follow(FOLLOWER, FOLLOWEE).followed()).isTrue();
            verify(userFollowMapper).insert(any(UserFollow.class));
            return;
        }

        assertThatThrownBy(() -> service.follow(FOLLOWER, FOLLOWEE))
                .isInstanceOf(BizException.class)
                .hasMessage(expectedMessage)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        // 命中即完全无副作用：不写关注行、不动计数、不发徽章、不清缓存
        verify(userFollowMapper, never()).insert(any(UserFollow.class));
        verify(userMapper, never()).adjustFollowerCount(anyLong(), anyInt());
        verify(userMapper, never()).adjustFollowingCount(anyLong(), anyInt());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
        verify(userSnapshotCache, never()).evictAfterCommit(anyLong());
    }

    @Test
    void submitsBothDirectionsInOneQueryAndLocksUsersFirst() {
        service.follow(FOLLOWER, FOLLOWEE);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<java.util.Collection<BlockPair>> pairs =
                org.mockito.ArgumentCaptor.forClass(java.util.Collection.class);
        verify(blockService).findBlockedPairs(pairs.capture());
        assertThat(pairs.getValue()).containsExactlyInAnyOrder(
                new BlockPair(FOLLOWEE, FOLLOWER), new BlockPair(FOLLOWER, FOLLOWEE));

        // 拉黑校验必须在拿到用户行锁之后：锁序保证与 block() 串行化
        InOrder order = inOrder(userMapper, blockService);
        order.verify(userMapper).selectByIdForUpdate(FOLLOWEE);
        order.verify(userMapper).selectByIdForUpdate(FOLLOWER);
        order.verify(blockService).findBlockedPairs(any());
    }

    @Test
    void unfollowIsNeverBlockedSoUsersCanAlwaysCleanUp() {
        when(blockService.findBlockedPairs(any())).thenReturn(
                Set.of(new BlockPair(FOLLOWER, FOLLOWEE), new BlockPair(FOLLOWEE, FOLLOWER)));
        when(userFollowMapper.delete(any())).thenReturn(1);

        // 撤回历史关注必须始终可用，否则互黑后关注配额永久卡死
        assertThat(service.unfollow(FOLLOWER, FOLLOWEE).followed()).isFalse();

        verify(blockService, never()).findBlockedPairs(any());
        verify(userMapper).adjustFollowingCount(FOLLOWER, -1);
    }

    private static User activeUser(Long id) {
        User user = new User();
        user.setId(id);
        user.setStatus(User.STATUS_ACTIVE);
        user.setFollowingCount(0);
        user.setFollowerCount(0);
        return user;
    }
}

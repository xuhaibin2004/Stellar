package com.stellarloft.identity.service;

import com.stellarloft.identity.cache.BlockCache;
import com.stellarloft.identity.entity.UserBlock;
import com.stellarloft.identity.map.UserBlockMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 注销清理：先查出受影响的双方，再删除，最后提交后驱逐所有相关用户的屏蔽缓存。
 */
class BlockCleanupParticipantTest {

    private UserBlockMapper userBlockMapper;
    private BlockCache blockCache;
    private BlockCleanupParticipant participant;

    @BeforeEach
    void setUp() {
        userBlockMapper = mock(UserBlockMapper.class);
        blockCache = mock(BlockCache.class);
        participant = new BlockCleanupParticipant(userBlockMapper, blockCache);
    }

    @Test
    void queriesAffectedPairsBeforeDeletingAndEvictsBothSides() {
        when(userBlockMapper.selectList(any())).thenReturn(List.of(
                blockRow(1L, 9L), blockRow(9L, 2L)));
        when(userBlockMapper.delete(any())).thenReturn(2);

        participant.deleteUserData(9L);

        InOrder order = inOrder(userBlockMapper, blockCache);
        order.verify(userBlockMapper).selectList(any());
        order.verify(userBlockMapper).delete(any());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> captor = ArgumentCaptor.forClass(Collection.class);
        order.verify(blockCache).evictUsersAfterCommit(captor.capture());
        assertThat(captor.getValue()).containsExactlyInAnyOrder(1L, 9L, 2L);
    }

    @Test
    void emptyAffectedSetStillDeletesWithoutCacheWork() {
        when(userBlockMapper.selectList(any())).thenReturn(List.of());

        participant.deleteUserData(9L);

        verify(userBlockMapper).delete(any());
        verify(blockCache).evictUsersAfterCommit(org.mockito.ArgumentMatchers.argThat(Collection::isEmpty));
        verify(blockCache, never()).evictAfterCommit(any());
    }

    private static UserBlock blockRow(Long blockerId, Long blockedId) {
        UserBlock row = new UserBlock();
        row.setBlockerId(blockerId);
        row.setBlockedId(blockedId);
        return row;
    }
}

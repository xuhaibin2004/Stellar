package com.stellarloft.identity.service;

import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.event.UserProjectionDeletedEvent;
import com.stellarloft.identity.map.UserMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class UserAnonymizeParticipantTest {

    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

    @Test
    void deletionEvictsUserAndUsernameIndex() {
        UserMapper userMapper = mock(UserMapper.class);
        UserSnapshotCache cache = mock(UserSnapshotCache.class);

        new UserAnonymizeParticipant(userMapper, cache, eventPublisher).deleteUserData(7L);

        verify(userMapper).anonymizeForDeletion(7L);
        verify(userMapper).deleteById(7L);
        verify(cache).evictAfterCommit(7L);
        verify(cache).evictUsernameIndexAfterCommit();
    }

    @Test
    void deletionPublishesProjectionEventInSameFlow() {
        UserMapper userMapper = mock(UserMapper.class);
        UserSnapshotCache cache = mock(UserSnapshotCache.class);

        new UserAnonymizeParticipant(userMapper, cache, eventPublisher).deleteUserData(7L);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue()).isInstanceOfSatisfying(UserProjectionDeletedEvent.class, event -> {
            assertThat(event.userId()).isEqualTo(7L);
            assertThat(event.username()).isEqualTo("deleted_7");
            assertThat(event.nickname()).isEqualTo("已注销用户");
        });
    }
}

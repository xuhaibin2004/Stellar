package com.stellarloft.identity.service;

import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.map.UserMapper;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class UserAnonymizeParticipantTest {

    @Test
    void deletionEvictsUserAndUsernameIndex() {
        UserMapper userMapper = mock(UserMapper.class);
        UserSnapshotCache cache = mock(UserSnapshotCache.class);

        new UserAnonymizeParticipant(userMapper, cache).deleteUserData(7L);

        verify(userMapper).anonymizeForDeletion(7L);
        verify(userMapper).deleteById(7L);
        verify(cache).evictAfterCommit(7L);
        verify(cache).evictUsernameIndexAfterCommit();
    }
}

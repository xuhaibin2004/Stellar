package com.stellarloft.identity.service;

import com.stellarloft.identity.map.UserOAuthAccountMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class OAuthAccountCleanupParticipantTest {

    @Test
    void deletesAllUserOAuthBindingsWithNonConflictingOrder() {
        UserOAuthAccountMapper mapper = mock(UserOAuthAccountMapper.class);
        OAuthAccountCleanupParticipant participant = new OAuthAccountCleanupParticipant(mapper);

        assertThat(participant.order()).isEqualTo(35);
        assertThat(participant.name()).isEqualTo("oauth-account-cleanup");

        participant.deleteUserData(42L);

        verify(mapper).deleteByUserId(42L);
    }
}

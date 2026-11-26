package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.entity.UserToken;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.identity.vo.RevokeAllSessionsResponse;
import com.stellarloft.identity.vo.SessionRevokeResponse;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.revocation.TokenRevocationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountSessionServiceImplTest {

    private UserTokenService userTokenService;
    private TokenRevocationStore revocationStore;
    private AccountSessionServiceImpl service;

    @BeforeEach
    void setUp() {
        userTokenService = mock(UserTokenService.class);
        revocationStore = mock(TokenRevocationStore.class);
        JwtProperties properties = new JwtProperties();
        properties.setAccessTokenExpireMinutes(30);
        service = new AccountSessionServiceImpl(userTokenService, revocationStore, properties);
    }

    @Test
    void revokeKillsRefreshRowAndItsAccessTokens() {
        UserToken row = row(9L, "session-9");
        when(userTokenService.findActiveByIdAndUserId(9L, 7L)).thenReturn(Optional.of(row));
        when(userTokenService.markRevoked(9L, UserTokenService.REASON_SESSION_REVOKED)).thenReturn(true);

        SessionRevokeResponse response = service.revoke(7L, 9L, "dev-1");

        assertThat(response.revoked()).isTrue();
        verify(revocationStore).revokeSession("session-9", Duration.ofMinutes(30));
    }

    @Test
    void revokeOthersKillsEveryRevokedSessionButLeavesCurrentDeviceAlone() {
        UserTokenService.RevokeOthersResult result =
                new UserTokenService.RevokeOthersResult(2, List.of("session-a", "session-b"));
        when(userTokenService.revokeOthers(7L, "dev-current")).thenReturn(result);

        RevokeAllSessionsResponse response = service.revokeOthers(7L, "dev-current");

        assertThat(response.revokedCount()).isEqualTo(2);
        verify(revocationStore).revokeSession("session-a", Duration.ofMinutes(30));
        verify(revocationStore).revokeSession("session-b", Duration.ofMinutes(30));
    }

    private static UserToken row(Long id, String sessionId) {
        UserToken row = new UserToken();
        row.setId(id);
        row.setSessionId(sessionId);
        row.setDeviceId("dev-1");
        return row;
    }
}

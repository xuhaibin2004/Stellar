package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.entity.UserToken;
import com.stellarloft.security.JwtProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TokenServiceTest {

    private static final String IP = "203.0.113.7";
    private static final String UA = "Mozilla/5.0";

    private UserTokenService userTokenService;
    private RefreshTokenReuseHandler reuseHandler;
    private TokenService service;

    @BeforeEach
    void setUp() {
        userTokenService = mock(UserTokenService.class);
        reuseHandler = mock(RefreshTokenReuseHandler.class);
        JwtProperties properties = new JwtProperties();
        properties.setRefreshTokenExpireDays(14);
        service = new TokenService(userTokenService, properties, reuseHandler);
    }

    @Test
    void validateReturnsSessionWithoutWriting() {
        UserToken row = row(UserTokenService.REASON_ROTATED, null);
        when(userTokenService.findByHash(anyString())).thenReturn(Optional.of(row));

        TokenService.RefreshTokenValidation session = service.validate("raw", IP, UA);

        assertThat(session.id()).isEqualTo(9L);
        assertThat(session.userId()).isEqualTo(7L);
        assertThat(session.sessionId()).isEqualTo("session-1");
        assertThat(session.deviceId()).isEqualTo("dev-1");
        verify(userTokenService, never()).markRevoked(any(), anyString());
    }

    @Test
    void rotatedTokenReplayTriggersFamilyRevocation() {
        when(userTokenService.findByHash(anyString()))
                .thenReturn(Optional.of(row(UserTokenService.REASON_ROTATED, LocalDateTime.now())));

        assertThatThrownBy(() -> service.validate("raw", IP, UA))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED));

        verify(reuseHandler).onReuse(7L, IP, UA);
    }

    @Test
    void loggedOutTokenReplayDoesNotTriggerFamilyRevocation() {
        when(userTokenService.findByHash(anyString()))
                .thenReturn(Optional.of(row(UserTokenService.REASON_LOGOUT, LocalDateTime.now())));

        assertThatThrownBy(() -> service.validate("raw", IP, UA))
                .isInstanceOf(BizException.class);

        verify(reuseHandler, never()).onReuse(any(), anyString(), anyString());
    }

    @Test
    void expiredTokenIsRejected() {
        UserToken row = row(null, null);
        row.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        when(userTokenService.findByHash(anyString())).thenReturn(Optional.of(row));

        assertThatThrownBy(() -> service.validate("raw", IP, UA))
                .isInstanceOf(BizException.class);
    }

    @Test
    void rotateKeepsSessionIdAndReturnsOnlyOneNewToken() {
        UserToken row = row(null, null);
        when(userTokenService.findByHash(anyString())).thenReturn(Optional.of(row));
        when(userTokenService.markRevoked(9L, UserTokenService.REASON_ROTATED)).thenReturn(true);

        TokenService.RotatedRefreshToken rotated = service.rotate(
                new TokenService.RefreshTokenValidation(9L, 7L, "session-1", "dev-1"), UA, IP, "dev-1");

        assertThat(rotated.sessionId()).isEqualTo("session-1");
        assertThat(rotated.rawToken()).isNotBlank();
        ArgumentCaptor<UserToken> captor = ArgumentCaptor.forClass(UserToken.class);
        verify(userTokenService).save(captor.capture());
        assertThat(captor.getValue().getSessionId()).isEqualTo("session-1");
    }

    @Test
    void concurrentRotationIsTreatedAsReplay() {
        when(userTokenService.markRevoked(eq(9L), eq(UserTokenService.REASON_ROTATED))).thenReturn(false);

        assertThatThrownBy(() -> service.rotate(
                new TokenService.RefreshTokenValidation(9L, 7L, "session-1", "dev-1"), UA, IP, "dev-1"))
                .isInstanceOf(BizException.class);

        verify(reuseHandler).onReuse(7L, IP, UA);
        verify(userTokenService, never()).save(any());
    }

    @Test
    void revokeReturnsSessionIdForAccessTokenRevocation() {
        when(userTokenService.findByHash(anyString()))
                .thenReturn(Optional.of(row(null, null)));
        when(userTokenService.markRevoked(9L, UserTokenService.REASON_LOGOUT)).thenReturn(true);

        assertThat(service.revoke("raw", 7L)).isEqualTo("session-1");
    }

    private static UserToken row(String revokedReason, LocalDateTime revokedAt) {
        UserToken row = new UserToken();
        row.setId(9L);
        row.setUserId(7L);
        row.setSessionId("session-1");
        row.setDeviceId("dev-1");
        row.setExpiresAt(LocalDateTime.now().plusDays(1));
        row.setRevokedReason(revokedReason);
        row.setRevokedAt(revokedAt);
        return row;
    }
}

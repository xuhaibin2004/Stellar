package com.stellarloft.identity.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RefreshTokenReuseHandlerTest {

    private final UserTokenService userTokenService = mock(UserTokenService.class);
    private final LoginAuditRecorder auditRecorder = mock(LoginAuditRecorder.class);
    private final RefreshTokenReuseHandler handler = new RefreshTokenReuseHandler(userTokenService, auditRecorder);

    @Test
    void revokesAllSessionsAndAuditsReuse() {
        handler.onReuse(7L, "203.0.113.7", "UA");

        verify(userTokenService).revokeAllByUserId(7L);
        verify(auditRecorder).record(7L, null, LoginAuditRecorder.FAILED,
                "REFRESH_TOKEN_REUSE", "203.0.113.7", "UA");
    }

    @Test
    void stillAuditsWhenRevocationFails() {
        doThrow(new IllegalStateException("db down")).when(userTokenService).revokeAllByUserId(7L);

        assertThatCode(() -> handler.onReuse(7L, "203.0.113.7", "UA"))
                .doesNotThrowAnyException();

        verify(auditRecorder).record(7L, null, LoginAuditRecorder.FAILED,
                "REFRESH_TOKEN_REUSE", "203.0.113.7", "UA");
    }
}

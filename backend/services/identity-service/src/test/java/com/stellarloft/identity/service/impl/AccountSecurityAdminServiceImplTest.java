package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserRecoveryCodeMapper;
import com.stellarloft.identity.outbox.AccountNoticeOutbox;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.moderation.api.AuditRecorder;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountSecurityAdminServiceImplTest {

    private final UserService userService = mock(UserService.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final UserTokenService userTokenService = mock(UserTokenService.class);
    private final TwoFactorService twoFactorService = mock(TwoFactorService.class);
    private final UserRecoveryCodeMapper recoveryCodeMapper = mock(UserRecoveryCodeMapper.class);
    private final AuditRecorder auditRecorder = mock(AuditRecorder.class);
    private final AccountNoticeOutbox outbox = mock(AccountNoticeOutbox.class);
    private final AccountSecurityAdminServiceImpl service = new AccountSecurityAdminServiceImpl(
            userService, userMapper, userTokenService, twoFactorService, recoveryCodeMapper, auditRecorder, outbox);

    @Test
    void resetAndEnablingRequiredRejectUnverifiedTarget() {
        User user = user();
        user.setEmailVerifiedAt(null);
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);

        assertThatThrownBy(() -> service.resetTwoFactor(1L, 7L))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.EMAIL_NOT_VERIFIED));
        assertThatThrownBy(() -> service.setRequired(1L, 7L, true))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.EMAIL_NOT_VERIFIED));

        verify(userService, never()).clearTotp(anyLong());
        verify(userService, never()).updateTotpRequired(anyLong(), anyInt());
        verify(outbox, never()).append(anyLong(), anyString(), any());
    }

    @Test
    void forceLogoutDoesNotRequireVerifiedEmail() {
        User user = user();
        user.setEmailVerifiedAt(null);
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);
        when(userTokenService.revokeAllByUserId(7L)).thenReturn(2);

        var response = service.forceLogout(1L, 7L);

        assertThat(response.revokedSessions()).isEqualTo(2);
        verify(outbox).append(eq(7L), eq("FORCE_LOGOUT"), any(java.time.LocalDateTime.class));
    }

    private static User user() {
        User user = new User();
        user.setId(7L);
        user.setEmail("a@b.com");
        user.setTotpSecret("encrypted");
        user.setTotpEnabledAt(java.time.LocalDateTime.now().minusHours(1));
        user.setTotpRequired(0);
        return user;
    }
}

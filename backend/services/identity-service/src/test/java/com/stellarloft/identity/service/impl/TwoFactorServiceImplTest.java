package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.domain.service.RecoveryCodes;
import com.stellarloft.identity.domain.service.TotpSecretCipher;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserRecoveryCodeMapper;
import com.stellarloft.identity.outbox.AccountNoticeOutbox;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.support.AccountRateLimiter;
import com.stellarloft.identity.support.LoginRateLimiter;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TwoFactorServiceImplTest {

    private final UserService userService = mock(UserService.class);
    private final UserMapper userMapper = mock(UserMapper.class);
    private final UserRecoveryCodeMapper recoveryCodeMapper = mock(UserRecoveryCodeMapper.class);
    private final TotpSecretCipher secretCipher = mock(TotpSecretCipher.class);
    private final AccountNoticeOutbox outbox = mock(AccountNoticeOutbox.class);
    private final LoginRateLimiter loginRateLimiter = mock(LoginRateLimiter.class);
    private final AccountRateLimiter accountRateLimiter = mock(AccountRateLimiter.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final TwoFactorServiceImpl service = new TwoFactorServiceImpl(userService, userMapper,
            recoveryCodeMapper, secretCipher, outbox, loginRateLimiter, accountRateLimiter, passwordEncoder,
            new TransactionTemplate(transactions));

    @Test
    void allSensitiveOperationsRequireVerifiedEmailBeforeConsumingCode() {
        User user = user();
        user.setEmailVerifiedAt(null);
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);

        assertEmailNotVerified(() -> service.setup(7L));
        assertEmailNotVerified(() -> service.enable(7L, "123456"));
        assertEmailNotVerified(() -> service.disable(7L, "password", "AAAA-BBBB-CCCC-DDDD"));
        assertEmailNotVerified(() -> service.regenerateRecoveryCodes(7L, "password", "AAAA-BBBB-CCCC-DDDD"));

        verify(recoveryCodeMapper, never()).consume(anyLong(), anyString(), any());
        verify(userService, never()).clearTotp(anyLong());
        verify(accountRateLimiter, never()).tryAcquire(anyString(), anyInt(), any());
        verify(outbox, never()).append(anyLong(), anyString(), any());
    }

    @Test
    void disableChecksPasswordBeforeLockAndCommitsOutboxWithCodeConsumption() {
        User user = user();
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        TransactionStatus status = mock(TransactionStatus.class);
        when(transactions.getTransaction(any())).thenReturn(status);
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(user);
        when(passwordEncoder.matches("password", "hash")).thenReturn(true);
        String code = "AAAA-BBBB-CCCC-DDDD";
        when(recoveryCodeMapper.consume(eq(7L), eq(RecoveryCodes.hash(RecoveryCodes.normalize(code))), any()))
                .thenReturn(1);

        service.disable(7L, "password", code);

        InOrder order = inOrder(passwordEncoder, userMapper, recoveryCodeMapper, userService, outbox, transactions);
        order.verify(passwordEncoder).matches("password", "hash");
        order.verify(userMapper).selectByIdForUpdate(7L);
        order.verify(recoveryCodeMapper).consume(eq(7L),
                eq(RecoveryCodes.hash(RecoveryCodes.normalize(code))), any());
        order.verify(userService).clearTotp(7L);
        order.verify(recoveryCodeMapper).deleteByUserId(7L);
        order.verify(outbox).append(eq(7L), eq("TWO_FACTOR_DISABLED"), any());
        order.verify(transactions).commit(status);
    }

    @Test
    void enforcedTotpIsCheckedBeforePasswordOrRateLimiter() {
        User user = user();
        user.setTotpRequired(1);
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        assertThatThrownBy(() -> service.disable(7L, "wrong", "123456"))
                .isInstanceOfSatisfying(BizException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.TWO_FACTOR_ENFORCED));
        verify(passwordEncoder, never()).matches(any(), any());
        verify(loginRateLimiter, never()).tryAcquire(anyString());
        verify(userMapper, never()).selectByIdForUpdate(7L);
    }

    @Test
    void wrongPasswordDoesNotLockUserAndChangedPasswordCannotRegenerateCodes() {
        when(userService.findById(7L)).thenReturn(Optional.of(user()));
        assertThatThrownBy(() -> service.disable(7L, "wrong", "123456"))
                .isInstanceOf(BizException.class);
        verify(userMapper, never()).selectByIdForUpdate(7L);

        User changed = user();
        changed.setPasswordHash("changed");
        when(userMapper.selectByIdForUpdate(7L)).thenReturn(changed);
        when(passwordEncoder.matches("password", "hash")).thenReturn(true);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        assertThatThrownBy(() -> service.regenerateRecoveryCodes(7L, "password", "123456"))
                .isInstanceOfSatisfying(BizException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.BAD_CREDENTIALS));
        InOrder order = inOrder(passwordEncoder, userMapper);
        order.verify(passwordEncoder).matches("password", "hash");
        order.verify(userMapper).selectByIdForUpdate(7L);
        verify(outbox, never()).append(anyLong(), anyString(), any());
    }

    private static void assertEmailNotVerified(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.EMAIL_NOT_VERIFIED));
    }

    private static User user() {
        User user = new User();
        user.setId(7L);
        user.setUsername("user");
        user.setEmail("a@b.com");
        user.setEmailVerifiedAt(LocalDateTime.now().minusDays(1));
        user.setPasswordHash("hash");
        user.setTotpSecret("encrypted");
        user.setTotpEnabledAt(LocalDateTime.now().minusHours(1));
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }
}

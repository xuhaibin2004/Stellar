package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.client.AccountMailClient;
import com.stellarloft.identity.config.MailClientProperties;
import com.stellarloft.identity.domain.service.AccountTokenPurpose;
import com.stellarloft.identity.dto.ChangePasswordRequest;
import com.stellarloft.identity.dto.ResetPasswordRequest;
import com.stellarloft.identity.dto.SetPasswordRequest;
import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.service.AccountTokenService;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.identity.support.AccountRateLimiter;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.identity.vo.ResetPasswordResponse;
import com.stellarloft.identity.vo.SetPasswordResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountPasswordServiceImplTest {

    private UserService userService;
    private UserTokenService userTokenService;
    private AccountTokenService tokenService;
    private AccountMailClient accountMailClient;
    private AccountRateLimiter accountRateLimiter;
    private LoginRateLimiter loginRateLimiter;
    private PasswordEncoder passwordEncoder;
    private AccountPasswordServiceImpl service;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        userTokenService = mock(UserTokenService.class);
        tokenService = mock(AccountTokenService.class);
        accountMailClient = mock(AccountMailClient.class);
        accountRateLimiter = mock(AccountRateLimiter.class);
        loginRateLimiter = mock(LoginRateLimiter.class);
        passwordEncoder = mock(PasswordEncoder.class);

        when(accountRateLimiter.tryAcquire(anyString(), anyInt(), any(Duration.class))).thenReturn(true);

        service = new AccountPasswordServiceImpl(
                userService, userTokenService, tokenService, accountMailClient,
                accountRateLimiter, loginRateLimiter, passwordEncoder, new MailClientProperties(),
                new TransactionTemplate(mock(PlatformTransactionManager.class)));
    }

    private static User user(Long id, String passwordHash, String email) {
        User u = new User();
        u.setId(id);
        u.setUsername("gh_dev");
        u.setEmail(email);
        u.setPasswordHash(passwordHash);
        u.setStatus(User.STATUS_ACTIVE);
        return u;
    }

    @Test
    void setsInitialPasswordForPasswordlessOAuthUser() {
        when(userService.findById(5L)).thenReturn(Optional.of(user(5L, "", "dev@example.com")));
        when(passwordEncoder.encode("Abcdef12")).thenReturn("$2a$10$encoded");
        when(userService.setInitialPasswordHash(5L, "$2a$10$encoded")).thenReturn(true);

        SetPasswordResponse response = service.setInitialPassword(5L, new SetPasswordRequest("Abcdef12"));

        assertThat(response.hasPassword()).isTrue();
        verify(accountMailClient).sendPasswordChangedNotice(eq(5L), eq("dev@example.com"), any(LocalDateTime.class));
    }

    @Test
    void rejectsSetInitialPasswordWhenUserAlreadyHasPassword() {
        when(userService.findById(5L)).thenReturn(Optional.of(user(5L, "$2a$10$existing", "dev@example.com")));

        assertThatThrownBy(() -> service.setInitialPassword(5L, new SetPasswordRequest("Abcdef12")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(userService, never()).setInitialPasswordHash(any(), anyString());
    }

    @Test
    void rejectsChangePasswordForPasswordlessUserWithClearStateError() {
        when(userService.findById(5L)).thenReturn(Optional.of(user(5L, "", null)));

        assertThatThrownBy(() -> service.change(5L, new ChangePasswordRequest("OldPass1", "NewPass2")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    void allowsResetPasswordForPasswordlessUserWithoutMatchingEmptyHash() {
        AccountToken row = new AccountToken();
        row.setId(100L);
        row.setUserId(5L);
        row.setPurpose(AccountTokenPurpose.RESET_PASSWORD.name());
        row.setExpiresAt(LocalDateTime.now().plusMinutes(10));
        when(tokenService.findByRaw("raw-tok")).thenReturn(Optional.of(row));
        when(userService.findById(5L)).thenReturn(Optional.of(user(5L, "", "dev@example.com")));
        when(tokenService.consume(100L)).thenReturn(true);
        when(passwordEncoder.encode("NewPass123")).thenReturn("$2a$10$new");

        ResetPasswordResponse resp = service.reset(new ResetPasswordRequest("raw-tok", "NewPass123"), "127.0.0.1");

        assertThat(resp.reset()).isTrue();
        verify(passwordEncoder, never()).matches(anyString(), anyString());
        verify(userService).updatePasswordHash(5L, "$2a$10$new");
    }
}

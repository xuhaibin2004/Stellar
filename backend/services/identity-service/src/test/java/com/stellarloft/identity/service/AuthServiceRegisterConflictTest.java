package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.dto.RegisterRequest;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.JwtTokenProvider;
import com.stellarloft.security.revocation.TokenRevocationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthServiceRegisterConflictTest {

    private UserService userService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$10$dummy");
        when(userService.existsUsername("stellar_dev")).thenReturn(false);
        when(userService.existsEmail("dev@example.com")).thenReturn(false);
        authService = new AuthService(
                userService,
                mock(UserTokenService.class),
                passwordEncoder,
                mock(JwtTokenProvider.class),
                new JwtProperties(),
                mock(TokenService.class),
                mock(LoginRateLimiter.class),
                mock(com.stellarloft.identity.api.TwoFactorService.class),
                mock(TokenRevocationStore.class),
                mock(LoginAuditRecorder.class),
                mock(RegistrationService.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(SensitiveContentGuard.class));
    }

    @Test
    void concurrentEmailConflictUsesFreshReadInsteadOfHardcodedUsernameError() {
        when(userService.createUser(any(User.class))).thenThrow(new DuplicateKeyException("uk_email"));
        when(userService.existsUsernameForUpdate("stellar_dev")).thenReturn(false);
        when(userService.existsEmailForUpdate("dev@example.com")).thenReturn(true);

        String password = "Aa1" + "2345678";
        RegisterRequest request = new RegisterRequest(
                "stellar_dev", "dev@example.com", null, "123456", password);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(BizException.class)
                .satisfies(ex -> assertThat(((BizException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.EMAIL_EXISTS));
    }
}

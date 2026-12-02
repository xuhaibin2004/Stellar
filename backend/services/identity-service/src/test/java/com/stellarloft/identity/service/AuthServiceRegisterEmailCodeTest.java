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
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 注册主流程与邮箱验证码的接线：验证码通过才建号、建号即写 email_verified_at、成功后删码。
 */
class AuthServiceRegisterEmailCodeTest {

    private static final String EMAIL = "dev@example.com";
    private static final String PASSWORD = "Aa1" + "2345678";

    private UserService userService;
    private PasswordEncoder passwordEncoder;
    private RegistrationService registrationService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        passwordEncoder = mock(PasswordEncoder.class);
        registrationService = mock(RegistrationService.class);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$10$dummy");
        when(userService.createUser(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(registrationService.assertRegistrationAllowed(any(), any(), any())).thenReturn(true);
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
                registrationService,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(SensitiveContentGuard.class));
    }

    @Test
    void verifiedEmailIsMarkedVerifiedAndCodeIsConsumed() {
        RegisterRequest request = new RegisterRequest(
                "Stellar_Dev", EMAIL, null, "123456", PASSWORD);

        authService.register(request);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userService).createUser(captor.capture());
        User created = captor.getValue();
        assertThat(created.getUsername()).isEqualTo("stellar_dev");
        assertThat(created.getEmail()).isEqualTo(EMAIL);
        assertThat(created.getEmailVerifiedAt()).isNotNull();
        assertThat(created.getPhone()).isNull();
        verify(registrationService).verifyEmailCode(EMAIL, "123456");
        verify(registrationService).consumeEmailCode(EMAIL);
    }

    @Test
    void policyRejectionSkipsPasswordHashingAndInsert() {
        when(registrationService.assertRegistrationAllowed(any(), any(), any()))
                .thenThrow(new BizException(ErrorCode.VALIDATION_FAILED, "手机号注册已暂时关闭"));

        RegisterRequest request = new RegisterRequest(
                "stellar_dev", EMAIL, "13800138000", "123456", PASSWORD);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        // 构造期的一次哑哈希之外不再有第二次 encode：策略被拒时不浪费 BCrypt
        verify(passwordEncoder, org.mockito.Mockito.times(1)).encode(anyString());
        verify(userService, never()).createUser(any(User.class));
        verify(registrationService, never()).consumeEmailCode(anyString());
    }

    @Test
    void invalidCodeIsRejectedBeforeInsertAndCodeIsNotConsumed() {
        org.mockito.Mockito.doThrow(new BizException(ErrorCode.REGISTER_CODE_INVALID))
                .when(registrationService).verifyEmailCode(EMAIL, "000000");

        RegisterRequest request = new RegisterRequest(
                "stellar_dev", EMAIL, null, "000000", PASSWORD);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.REGISTER_CODE_INVALID));

        verify(userService, never()).createUser(any(User.class));
        verify(registrationService, never()).consumeEmailCode(anyString());
    }

    @Test
    void rollbackModeDoesNotMarkEmailVerified() {
        // 验证码开关关闭：策略返回 false，邮箱未经验证（与改造前一致）
        when(registrationService.assertRegistrationAllowed(any(), any(), any())).thenReturn(false);
        RegisterRequest request = new RegisterRequest("stellar_dev", EMAIL, null, null, PASSWORD);

        authService.register(request);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userService).createUser(captor.capture());
        assertThat(captor.getValue().getEmailVerifiedAt()).isNull();
    }
}

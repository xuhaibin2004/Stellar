package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.sensitive.MatchMode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.common.sensitive.SensitiveWordRule;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.dto.RegisterRequest;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.JwtTokenProvider;
import com.stellarloft.security.revocation.TokenRevocationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 注册入口的敏感词防线（阶段四）：用户名命中即拒收，且<b>不消耗邮箱验证码</b>。
 *
 * <p><b>为什么顺序是重点</b>：{@code RegistrationService.verifyEmailCode} 每错一次都会消耗
 * {@code max-verify-attempts}（默认 5）里的一次机会。若敏感词校验排在它之后，
 * 用户会经历「填对验证码 → 被告知用户名含敏感词 → 改名 → 再填码」的循环，
 * 改几次名字就把码烧光，最后连正确验证码都用不了——而他从头到尾没做错任何事。
 * 本类第一条用例就是钉这条顺序。
 */
class AuthServiceSensitiveWordTest {

    private static final String EMAIL = "dev@example.com";
    private static final String PASSWORD = "Aa1" + "2345678";

    private UserService userService;
    private RegistrationService registrationService;
    private PasswordEncoder passwordEncoder;
    private SensitiveWordMatcher matcher;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        registrationService = mock(RegistrationService.class);
        passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$10$dummy");
        when(registrationService.assertRegistrationAllowed(any(), any(), any())).thenReturn(true);
        when(userService.createUser(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        matcher = new SensitiveWordMatcher("");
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
                new SensitiveContentGuard(matcher, true));
    }

    @Test
    void sensitiveUsernameIsRejectedBeforeTheEmailCodeIsConsumed() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("badword", MatchMode.CONTAINS)), 1L);

        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("badword_user", EMAIL, null, "123456", PASSWORD)))
                .isInstanceOf(BizException.class)
                .hasMessage(SensitiveContentGuard.REJECT_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        // 验证码既没被校验（不消耗尝试次数）也没被删除（不留「码已用掉但没建号」的黑洞）
        verify(registrationService, never()).verifyEmailCode(anyString(), anyString());
        verify(registrationService, never()).consumeEmailCode(anyString());
        verify(userService, never()).createUser(any(User.class));
    }

    @Test
    void rejectionHappensBeforePasswordHashing() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("badword", MatchMode.CONTAINS)), 1L);

        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("badword_user", EMAIL, null, "123456", PASSWORD)))
                .isInstanceOf(BizException.class);

        // 构造期那次哑哈希之外不再有第二次 encode：被拒的注册不该白烧一次 BCrypt（CPU 密集）
        verify(passwordEncoder, times(1)).encode(anyString());
    }

    @Test
    void removingTheWordLetsRegistrationThrough() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("badword", MatchMode.CONTAINS)), 1L);
        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("badword_user", EMAIL, null, "123456", PASSWORD)))
                .isInstanceOf(BizException.class);

        // 管理员停用/删除该词 → 全量替换为空集 → 立刻放行
        assertThat(matcher.updateDynamicRules(List.of(), 2L)).isTrue();

        assertThat(authService.register(
                new RegisterRequest("badword_user", EMAIL, null, "123456", PASSWORD)).username())
                .isEqualTo("badword_user");
        verify(userService).createUser(any(User.class));
        verify(registrationService).consumeEmailCode(EMAIL);
    }

    @Test
    void staticBaselineAlsoBlocksRegistration() {
        // 静态基线（环境变量 STELLAR_SENSITIVE_WORDS）与动态词库共用同一个内核，同样生效
        SensitiveWordMatcher withBaseline = new SensitiveWordMatcher("emergencyword");
        AuthService serviceWithBaseline = new AuthService(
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
                new SensitiveContentGuard(withBaseline, true));

        assertThatThrownBy(() -> serviceWithBaseline.register(
                new RegisterRequest("emergencyword_user", EMAIL, null, "123456", PASSWORD)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        verify(userService, never()).createUser(any(User.class));
    }
}

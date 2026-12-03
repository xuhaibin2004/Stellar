package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.BannedAccountSnapshot;
import com.stellarloft.identity.api.BannedAccountVerifyRequest;
import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.identity.api.UserPunishmentSnapshot;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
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

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code AuthService#verifyBannedCredentials} 的单元测试：申诉系统无登录态封禁凭证核验
 * （{@code POST /internal/users/verify-banned-credentials}）。
 *
 * <p>与 {@code AuthServiceLoginGuardTest} 同口径：三维度限流、哑哈希防计时侧信道、统一 BAD_CREDENTIALS；
 * 额外覆盖「密码正确但未封禁 -> STATE_NOT_ALLOWED」与「密码正确且已封禁 -> 返回快照」两条本方法特有分支。
 */
class AuthServiceVerifyBannedCredentialsTest {

    private static final String IP = "203.0.113.7";
    private static final String UA = "Mozilla/5.0";
    private static final String DUMMY_HASH = "$2a$10$dummyhashdummyhashdummyhashdummyhashdummy";

    private UserService userService;
    private PasswordEncoder passwordEncoder;
    private LoginRateLimiter loginRateLimiter;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        passwordEncoder = mock(PasswordEncoder.class);
        loginRateLimiter = mock(LoginRateLimiter.class);
        when(passwordEncoder.encode(anyString())).thenReturn(DUMMY_HASH);

        authService = new AuthService(userService, mock(UserTokenService.class), passwordEncoder,
                mock(JwtTokenProvider.class), new JwtProperties(), mock(TokenService.class),
                loginRateLimiter, mock(TwoFactorService.class), mock(TokenRevocationStore.class),
                mock(LoginAuditRecorder.class), mock(RegistrationService.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(SensitiveContentGuard.class));
    }

    private static BannedAccountVerifyRequest request(String account, String password) {
        return new BannedAccountVerifyRequest(account, password, IP, UA);
    }

    private static User user(long id, String passwordHash) {
        User user = new User();
        user.setId(id);
        user.setUsername("stellar_dev");
        user.setPasswordHash(passwordHash);
        user.setRole(User.ROLE_USER);
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }

    @Test
    void unknownAccountRunsDummyHashAndThrowsBadCredentials() {
        when(userService.findByUsername(anyString())).thenReturn(Optional.empty());
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.verifyBannedCredentials(request("ghost", "pwd")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.BAD_CREDENTIALS));

        verify(passwordEncoder, times(1)).matches(eq("pwd"), anyString());
        // 绝不能在未验证密码前就查询封禁状态
        verify(userService, never()).punishmentStatus(any());
    }

    @Test
    void wrongPasswordThrowsBadCredentialsWithoutLeakingBanState() {
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(user(7L, DUMMY_HASH)));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.verifyBannedCredentials(request("stellar_dev", "wrong")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.BAD_CREDENTIALS));

        verify(userService, never()).punishmentStatus(any());
    }

    @Test
    void passwordlessOAuthAccountRunsDummyHashAndThrowsBadCredentials() {
        User oauthOnly = user(12L, "");
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(oauthOnly));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.verifyBannedCredentials(request("stellar_dev", "pwd")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.BAD_CREDENTIALS));

        verify(passwordEncoder, times(1)).matches(eq("pwd"), eq(DUMMY_HASH));
    }

    @Test
    void correctPasswordButNotBannedThrowsStateNotAllowedOnlyAfterPasswordVerified() {
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(user(7L, DUMMY_HASH)));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        when(userService.punishmentStatus(7L)).thenReturn(
                new UserPunishmentSnapshot(7L, User.STATUS_ACTIVE, null, null, null));

        assertThatThrownBy(() -> authService.verifyBannedCredentials(request("stellar_dev", "pwd")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(userService).punishmentStatus(7L);
    }

    @Test
    void correctPasswordAndBannedReturnsSnapshotWithoutIssuingTokens() {
        LocalDateTime bannedUntil = LocalDateTime.of(2099, 1, 1, 0, 0);
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(user(7L, DUMMY_HASH)));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        when(userService.punishmentStatus(7L)).thenReturn(
                new UserPunishmentSnapshot(7L, User.STATUS_BANNED, bannedUntil, null, "spam"));

        BannedAccountSnapshot snapshot = authService.verifyBannedCredentials(request("stellar_dev", "pwd"));

        assertThat(snapshot.userId()).isEqualTo(7L);
        assertThat(snapshot.bannedUntil()).isEqualTo(bannedUntil);
        assertThat(snapshot.punishReason()).isEqualTo("spam");
    }

    @Test
    void rateLimitedCallNeverTouchesPasswordOrBanState() {
        doThrow(new BizException(ErrorCode.TOO_MANY_REQUESTS))
                .when(loginRateLimiter).tryAcquireAll(any());

        assertThatThrownBy(() -> authService.verifyBannedCredentials(request("stellar_dev", "pwd")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS));

        verify(passwordEncoder, never()).matches(anyString(), anyString());
        verify(userService, never()).punishmentStatus(any());
    }

    @Test
    void nullRequestIsRejectedWithValidationFailedInsteadOfNpe() {
        assertThatThrownBy(() -> authService.verifyBannedCredentials(null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        verify(loginRateLimiter, never()).tryAcquireAll(any());
    }

    @Test
    void blankFieldsAreRejectedBeforeAnyRateLimitOrCredentialCheck() {
        // 契约 DTO 无校验注解，内部调用方传空字段时必须显式拦成 400/10001，不能一路抛到 NPE/500
        assertThatThrownBy(() -> authService.verifyBannedCredentials(
                new BannedAccountVerifyRequest(" ", "pwd", IP, UA)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> authService.verifyBannedCredentials(
                new BannedAccountVerifyRequest("stellar_dev", " ", IP, UA)))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> authService.verifyBannedCredentials(
                new BannedAccountVerifyRequest("stellar_dev", "pwd", " ", UA)))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> authService.verifyBannedCredentials(
                new BannedAccountVerifyRequest(null, "pwd", IP, UA)))
                .isInstanceOf(BizException.class);

        verify(loginRateLimiter, never()).tryAcquireAll(any());
        verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    void acquiresThreeIndependentDimensionsUnderADedicatedKeyNamespace() {
        when(userService.findByUsername(anyString())).thenReturn(Optional.empty());
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.verifyBannedCredentials(request("stellar_dev", "pwd")))
                .isInstanceOf(BizException.class);

        // 使用独立的 key 命名空间（ban-verify:），不与真实登录的限流桶共享/互相误伤
        verify(loginRateLimiter).tryAcquireAll(argThat(dims ->
                dims != null
                        && dims.size() == 3
                        && dims.stream().anyMatch(d -> ("ban-verify:" + IP + "|stellar_dev").equals(d.key()))
                        && dims.stream().anyMatch(d -> "ban-verify-account:stellar_dev".equals(d.key()))
                        && dims.stream().anyMatch(d -> ("ban-verify-ip:" + IP).equals(d.key()))));
    }
}

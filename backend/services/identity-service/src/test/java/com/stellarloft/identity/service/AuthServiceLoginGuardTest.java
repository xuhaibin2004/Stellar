package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.identity.dto.LoginRequest;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.support.InMemoryLoginRateLimiter;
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
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录守卫的单元测试：三维度限流、哑哈希防计时侧信道、封禁/限流/成功三类审计。
 *
 * <p>只覆盖安全相关行为，不覆盖签发细节（那属于 {@code TokenService} / {@code JwtTokenProvider} 的测试）。
 */
class AuthServiceLoginGuardTest {

    private static final String IP = "203.0.113.7";
    private static final String UA = "Mozilla/5.0";
    /** 哑哈希与真实哈希都返回这个值，让 anyString() 匹配器能命中（null 不会被 anyString 匹配） */
    private static final String DUMMY_HASH = "$2a$10$dummyhashdummyhashdummyhashdummyhashdummy";

    private UserService userService;
    private UserTokenService userTokenService;
    private PasswordEncoder passwordEncoder;
    private JwtTokenProvider jwtTokenProvider;
    private JwtProperties jwtProperties;
    private TokenService tokenService;
    private LoginRateLimiter loginRateLimiter;
    private TwoFactorService twoFactorService;
    private TokenRevocationStore revocationStore;
    private LoginAuditRecorder auditRecorder;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        userTokenService = mock(UserTokenService.class);
        passwordEncoder = mock(PasswordEncoder.class);
        jwtTokenProvider = mock(JwtTokenProvider.class);
        jwtProperties = new JwtProperties();
        tokenService = mock(TokenService.class);
        loginRateLimiter = mock(LoginRateLimiter.class);
        twoFactorService = mock(TwoFactorService.class);
        revocationStore = mock(TokenRevocationStore.class);
        auditRecorder = mock(LoginAuditRecorder.class);
        // 构造器会用 encode 生成哑哈希：先给出非 null 返回值，后面的 matches(anyString(), anyString()) 才能匹配
        when(passwordEncoder.encode(anyString())).thenReturn(DUMMY_HASH);
        authService = new AuthService(userService, userTokenService, passwordEncoder, jwtTokenProvider,
                jwtProperties, tokenService, loginRateLimiter, twoFactorService, revocationStore, auditRecorder,
                mock(RegistrationService.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(SensitiveContentGuard.class));
    }

    private static LoginRequest request(String account, String password) {
        return new LoginRequest(account, password);
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("stellar_dev");
        user.setNickname("Stellar");
        user.setPasswordHash(DUMMY_HASH);
        user.setRole(User.ROLE_USER);
        user.setStatus(User.STATUS_ACTIVE);
        return user;
    }

    @Test
    void unknownAccountStillRunsOnePasswordHashComparison() {
        // 账号不存在：必须仍跑一次 BCrypt（哑哈希），否则响应耗时可区分账号是否存在
        when(userService.findByUsername(anyString())).thenReturn(Optional.empty());
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.login(request("ghost", "pwd"), IP, UA))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.BAD_CREDENTIALS));

        verify(passwordEncoder, times(1)).matches(eq("pwd"), anyString());
    }

    @Test
    void failureAtomicallyAcquiresAllThreeDimensionsOnceAtEntry() {
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(user(7L)));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.login(request("stellar_dev", "wrong"), IP, UA))
                .isInstanceOf(BizException.class);

        verify(loginRateLimiter).tryAcquireAll(argThat(dims ->
                dims != null
                        && dims.size() == 3
                        && dims.stream().anyMatch(d -> ("login:" + IP + "|stellar_dev").equals(d.key()) && d.limit() == 5)
                        && dims.stream().anyMatch(d -> "login-account:stellar_dev".equals(d.key()) && d.limit() == 15)
                        && dims.stream().anyMatch(d -> ("login-ip:" + IP).equals(d.key()) && d.limit() == 30)));
        verify(loginRateLimiter, never()).tryAcquire(anyString());
        verify(auditRecorder).record(eq(7L), eq("stellar_dev"), eq(LoginAuditRecorder.FAILED),
                eq("BAD_CREDENTIALS"), eq(IP), eq(UA));
    }

    @Test
    void concurrentWrongPasswordRequestsNeverBypassIpAccountLimit() throws InterruptedException {
        InMemoryLoginRateLimiter realLimiter = new InMemoryLoginRateLimiter();
        AuthService concurrentAuth = new AuthService(userService, userTokenService, passwordEncoder,
                jwtTokenProvider, jwtProperties, tokenService, realLimiter, twoFactorService,
                revocationStore, auditRecorder,
                mock(RegistrationService.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(SensitiveContentGuard.class));
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(user(7L)));
        when(passwordEncoder.matches(anyString(), anyString())).thenAnswer(inv -> {
            Thread.sleep(20L);
            return false;
        });

        int threads = 20;
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(threads);
        AtomicInteger badCredentials = new AtomicInteger();
        AtomicInteger rateLimited = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try {
                        startGate.await();
                        concurrentAuth.login(request("stellar_dev", "wrong"), IP, UA);
                    } catch (BizException e) {
                        if (e.getErrorCode() == ErrorCode.BAD_CREDENTIALS) {
                            badCredentials.incrementAndGet();
                        } else if (e.getErrorCode() == ErrorCode.TOO_MANY_REQUESTS) {
                            rateLimited.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        doneGate.countDown();
                    }
                });
            }
            startGate.countDown();
            doneGate.await();
        } finally {
            pool.shutdownNow();
        }

        assertThat(badCredentials.get()).isEqualTo(5);
        assertThat(rateLimited.get()).isEqualTo(15);
        verify(passwordEncoder, times(5)).matches(eq("wrong"), anyString());
    }

    @Test
    void rateLimitedLoginIsAuditedAndDoesNotTouchPassword() {
        doThrow(new BizException(ErrorCode.TOO_MANY_REQUESTS))
                .when(loginRateLimiter).tryAcquireAll(any());

        assertThatThrownBy(() -> authService.login(request("stellar_dev", "pwd"), IP, UA))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS));

        verify(passwordEncoder, never()).matches(anyString(), anyString());
        verify(auditRecorder).record(isNull(), eq("stellar_dev"), eq(LoginAuditRecorder.RATE_LIMITED),
                eq("TOO_MANY_REQUESTS"), eq(IP), eq(UA));
    }

    @Test
    void blockedAccountIsAuditedAsBlocked() {
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(user(7L)));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        // requireLoginAllowed 也是 void 方法
        doThrow(new BizException(ErrorCode.ACCOUNT_DISABLED))
                .when(userService).requireLoginAllowed(7L);

        assertThatThrownBy(() -> authService.login(request("stellar_dev", "pwd"), IP, UA))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.ACCOUNT_DISABLED));

        verify(auditRecorder).record(eq(7L), eq("stellar_dev"), eq(LoginAuditRecorder.BLOCKED),
                eq("ACCOUNT_DISABLED"), eq(IP), eq(UA));
    }

    @Test
    void successResetsAccountScopedDimensionsOnly() {
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(user(7L)));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        when(twoFactorService.isEnabled(7L)).thenReturn(false);
        when(jwtTokenProvider.createAccessToken(eq(7L), eq(User.ROLE_USER), anyString()))
                .thenReturn("access-token");
        when(tokenService.issue(eq(7L), any(), any(), any(), anyString()))
                .thenReturn(new TokenService.IssuedRefreshToken(7L, "session-7", "refresh-token"));
        when(userService.listTechTags(7L)).thenReturn(List.of());

        authService.login(request("stellar_dev", "pwd"), IP, UA);

        verify(loginRateLimiter).resetAll(argThat(keys ->
                keys != null
                        && keys.size() == 2
                        && keys.contains("login:" + IP + "|stellar_dev")
                        && keys.contains("login-account:stellar_dev")));
        verify(loginRateLimiter, never()).reset("login-ip:" + IP);
        verify(auditRecorder).record(eq(7L), eq("stellar_dev"), eq(LoginAuditRecorder.SUCCESS),
                isNull(), eq(IP), eq(UA));
    }

    @Test
    void twoFactorLoginIsAuditedAsChallenge() {
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(user(7L)));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
        when(twoFactorService.isEnabled(7L)).thenReturn(true);
        when(jwtTokenProvider.createTwoFactorChallenge(7L, User.ROLE_USER)).thenReturn("challenge");

        authService.login(request("stellar_dev", "pwd"), IP, UA);

        verify(auditRecorder).record(eq(7L), eq("stellar_dev"), eq(LoginAuditRecorder.CHALLENGE),
                eq("TWO_FACTOR_REQUIRED"), eq(IP), eq(UA));
    }

    @Test
    void dummyHashIsComputedOnceAtConstruction() {
        // 用独立 mock 断言：构造时 encode 恰好一次，之后每次登录复用（不随请求增加 BCrypt 开销）
        PasswordEncoder freshEncoder = mock(PasswordEncoder.class);
        when(freshEncoder.encode(anyString())).thenReturn(DUMMY_HASH);

        new AuthService(userService, userTokenService, freshEncoder, jwtTokenProvider, jwtProperties,
                tokenService, loginRateLimiter, twoFactorService, revocationStore, auditRecorder,
                mock(RegistrationService.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(SensitiveContentGuard.class));

        verify(freshEncoder, times(1)).encode(anyString());
    }

    @Test
    void passwordlessOAuthAccountStillRunsDummyHashComparisonOnPasswordLogin() {
        User oauthOnlyUser = user(12L);
        oauthOnlyUser.setPasswordHash("");
        when(userService.findByUsername(anyString())).thenReturn(Optional.of(oauthOnlyUser));
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> authService.login(request("stellar_dev", "pwd"), IP, UA))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.BAD_CREDENTIALS));

        verify(passwordEncoder, times(1)).matches(eq("pwd"), eq(DUMMY_HASH));
        verify(auditRecorder).record(eq(12L), eq("stellar_dev"), eq(LoginAuditRecorder.FAILED),
                eq("BAD_CREDENTIALS"), eq(IP), eq(UA));
    }

    @Test
    void completeOAuthLoginEnforcesBanTwoFactorAndIssuesTokens() {
        User target = user(21L);
        // 1. 封禁账号：记 BLOCKED 审计并拒绝
        doThrow(new BizException(ErrorCode.ACCOUNT_DISABLED))
                .when(userService).requireLoginAllowed(21L);
        assertThatThrownBy(() -> authService.completeOAuthLogin(target, "stellar_dev", "OAUTH_GITHUB", IP, UA, "dev-1"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.ACCOUNT_DISABLED));
        verify(auditRecorder).record(eq(21L), eq("stellar_dev"), eq(LoginAuditRecorder.BLOCKED),
                eq("ACCOUNT_DISABLED"), eq(IP), eq(UA));

        // 2. 开启 2FA：返回挑战并记 CHALLENGE 审计
        User active = user(22L);
        when(twoFactorService.isEnabled(22L)).thenReturn(true);
        when(jwtTokenProvider.createTwoFactorChallenge(22L, User.ROLE_USER)).thenReturn("2fa-ch");

        var challengeResp = authService.completeOAuthLogin(active, "stellar_dev", "OAUTH_GITHUB", IP, UA, "dev-1");
        assertThat(challengeResp.twoFactorRequired()).isTrue();
        assertThat(challengeResp.challengeToken()).isEqualTo("2fa-ch");
        verify(auditRecorder).record(eq(22L), eq("stellar_dev"), eq(LoginAuditRecorder.CHALLENGE),
                eq("OAUTH_GITHUB_2FA"), eq(IP), eq(UA));

        // 3. 正常登录：签发双 token（携带 deviceId）并记 SUCCESS 审计
        User normal = user(23L);
        when(twoFactorService.isEnabled(23L)).thenReturn(false);
        when(jwtTokenProvider.createAccessToken(eq(23L), eq(User.ROLE_USER), anyString())).thenReturn("at-23");
        when(tokenService.issue(eq(23L), eq(UA), eq(IP), eq("dev-1"), anyString()))
                .thenReturn(new TokenService.IssuedRefreshToken(23L, "session-23", "rt-23"));
        when(userService.listTechTags(23L)).thenReturn(List.of());

        var successResp = authService.completeOAuthLogin(normal, "stellar_dev", "OAUTH_GITHUB", IP, UA, "dev-1");
        assertThat(successResp.accessToken()).isEqualTo("at-23");
        assertThat(successResp.refreshToken()).isEqualTo("rt-23");
        verify(auditRecorder).record(eq(23L), eq("stellar_dev"), eq(LoginAuditRecorder.SUCCESS),
                eq("OAUTH_GITHUB"), eq(IP), eq(UA));
    }
}

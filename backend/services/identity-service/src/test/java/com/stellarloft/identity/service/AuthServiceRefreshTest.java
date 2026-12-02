package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.dto.RefreshRequest;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.identity.vo.LoginResponse;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.JwtTokenProvider;
import com.stellarloft.security.revocation.TokenRevocationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceRefreshTest {

    private static final String IP = "203.0.113.7";
    private static final String UA = "Mozilla/5.0";
    private static final String RAW_REFRESH = "refresh-raw";

    private UserService userService;
    private TokenService tokenService;
    private JwtTokenProvider jwtTokenProvider;
    private TwoFactorService twoFactorService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        UserTokenService userTokenService = mock(UserTokenService.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$10$dummyhashdummyhashdummyhashdummyhashdummy");
        jwtTokenProvider = mock(JwtTokenProvider.class);
        JwtProperties jwtProperties = new JwtProperties();
        tokenService = mock(TokenService.class);
        LoginRateLimiter loginRateLimiter = mock(LoginRateLimiter.class);
        twoFactorService = mock(TwoFactorService.class);
        TokenRevocationStore revocationStore = mock(TokenRevocationStore.class);
        LoginAuditRecorder auditRecorder = mock(LoginAuditRecorder.class);
        authService = new AuthService(userService, userTokenService, passwordEncoder, jwtTokenProvider,
                jwtProperties, tokenService, loginRateLimiter, twoFactorService, revocationStore, auditRecorder,
                mock(RegistrationService.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(SensitiveContentGuard.class));
    }

    @Test
    void refreshValidatesUserBeforeRotatingAndUsesRotatedTokenOnce() {
        when(tokenService.validate(RAW_REFRESH, IP, UA))
                .thenReturn(new TokenService.RefreshTokenValidation(9L, 7L, "session-1", "dev-1"));
        when(userService.findById(7L)).thenReturn(Optional.of(user(7L)));
        when(twoFactorService.isEnabled(7L)).thenReturn(false);
        when(tokenService.rotate(any(), eq(UA), eq(IP), eq("dev-1")))
                .thenReturn(new TokenService.RotatedRefreshToken(7L, "session-1", "rotated-refresh"));
        when(jwtTokenProvider.createAccessToken(7L, User.ROLE_USER, "session-1")).thenReturn("access-1");
        when(userService.listTechTags(7L)).thenReturn(List.of());

        LoginResponse response = authService.refresh(new RefreshRequest(RAW_REFRESH), IP, UA, null);

        assertThat(response.accessToken()).isEqualTo("access-1");
        assertThat(response.refreshToken()).isEqualTo("rotated-refresh");
        verify(tokenService, times(1)).rotate(any(), anyString(), anyString(), any());
        verify(tokenService, never()).issue(anyLong(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void bannedUserDoesNotRotateOrIssueTokens() {
        when(tokenService.validate(RAW_REFRESH, IP, UA))
                .thenReturn(new TokenService.RefreshTokenValidation(9L, 7L, "session-1", "dev-1"));
        when(userService.findById(7L)).thenReturn(Optional.of(user(7L)));
        doThrow(new BizException(ErrorCode.ACCOUNT_DISABLED))
                .when(userService).requireLoginAllowed(7L);

        assertThatThrownBy(() -> authService.refresh(new RefreshRequest(RAW_REFRESH), IP, UA, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.ACCOUNT_DISABLED));

        verify(tokenService, never()).rotate(any(), anyString(), anyString(), any());
    }

    @Test
    void forcedTwoFactorWithoutEnrollmentBlocksRefresh() {
        User user = user(7L);
        user.setTotpRequired(1);
        when(tokenService.validate(RAW_REFRESH, IP, UA))
                .thenReturn(new TokenService.RefreshTokenValidation(9L, 7L, "session-1", "dev-1"));
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        when(twoFactorService.isEnabled(7L)).thenReturn(false);

        assertThatThrownBy(() -> authService.refresh(new RefreshRequest(RAW_REFRESH), IP, UA, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED));

        verify(tokenService, never()).rotate(any(), anyString(), anyString(), any());
    }

    @Test
    void revokedRefreshTokenFailsBeforeUserLookup() {
        when(tokenService.validate(RAW_REFRESH, IP, UA))
                .thenThrow(new BizException(ErrorCode.UNAUTHORIZED));

        assertThatThrownBy(() -> authService.refresh(new RefreshRequest(RAW_REFRESH), IP, UA, null))
                .isInstanceOf(BizException.class);

        verify(userService, never()).findById(anyLong());
    }

    @Test
    void bothRefreshOverloadsAreTransactional() throws Exception {
        assertThat(AuthService.class
                .getMethod("refresh", RefreshRequest.class, String.class, String.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(AuthService.class
                .getMethod("refresh", RefreshRequest.class, String.class, String.class, String.class)
                .isAnnotationPresent(Transactional.class)).isTrue();
    }

    private static User user(long id) {
        User user = new User();
        user.setId(id);
        user.setUsername("stellar_dev");
        user.setRole(User.ROLE_USER);
        return user;
    }
}

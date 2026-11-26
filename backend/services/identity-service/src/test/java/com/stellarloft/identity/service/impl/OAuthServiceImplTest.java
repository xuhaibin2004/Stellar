package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.client.GitHubOAuthClient;
import com.stellarloft.identity.client.GitHubOAuthClient.GitHubUserProfile;
import com.stellarloft.identity.config.GitHubOAuthProperties;
import com.stellarloft.identity.config.RegistrationProperties;
import com.stellarloft.identity.domain.service.OAuthProviders;
import com.stellarloft.identity.dto.OAuthCallbackRequest;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserOAuthAccount;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.map.UserOAuthAccountMapper;
import com.stellarloft.identity.service.AuthService;
import com.stellarloft.identity.service.LoginAuditRecorder;
import com.stellarloft.identity.service.OAuthAccountProvisioner;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.support.AccountRateLimiter;
import com.stellarloft.identity.support.InMemoryOAuthStateStore;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.identity.vo.LoginResponse;
import com.stellarloft.identity.vo.LoginUserResponse;
import com.stellarloft.identity.vo.OAuthAuthorizeResponse;
import com.stellarloft.identity.vo.OAuthBindingItem;
import com.stellarloft.identity.vo.OAuthUnbindResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

class OAuthServiceImplTest {

    private static final String IP = "203.0.113.10";
    private static final String UA = "Mozilla/5.0";
    private static final String DEVICE_ID = "dev-browser-1";

    private GitHubOAuthProperties properties;
    private InMemoryOAuthStateStore stateStore;
    private GitHubOAuthClient gitHubClient;
    private UserOAuthAccountMapper oauthAccountMapper;
    private UserService userService;
    private OAuthAccountProvisioner provisioner;
    private AuthService authService;
    private LoginRateLimiter loginRateLimiter;
    private AccountRateLimiter accountRateLimiter;
    private LoginAuditRecorder auditRecorder;
    private RegistrationProperties registrationProperties;
    private OAuthServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new GitHubOAuthProperties();
        properties.setEnabled(true);
        properties.setClientId("client-id-1");
        properties.setClientSecret("client-secret-1");
        properties.setRedirectUri("http://localhost:5173/oauth/github/callback");
        stateStore = new InMemoryOAuthStateStore();
        gitHubClient = mock(GitHubOAuthClient.class);
        oauthAccountMapper = mock(UserOAuthAccountMapper.class);
        userService = mock(UserService.class);
        provisioner = mock(OAuthAccountProvisioner.class);
        authService = mock(AuthService.class);
        loginRateLimiter = mock(LoginRateLimiter.class);
        accountRateLimiter = mock(AccountRateLimiter.class);
        auditRecorder = mock(LoginAuditRecorder.class);
        registrationProperties = new RegistrationProperties();

        when(accountRateLimiter.tryAcquire(anyString(), anyInt(), any(Duration.class))).thenReturn(true);

        service = new OAuthServiceImpl(
                properties, stateStore, gitHubClient, oauthAccountMapper, userService,
                provisioner, authService, loginRateLimiter, accountRateLimiter, auditRecorder,
                registrationProperties,
                new TransactionTemplate(mock(PlatformTransactionManager.class)));
    }

    private static User sampleUser(Long id, String username, String passwordHash) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setNickname(username);
        u.setPasswordHash(passwordHash);
        u.setRole(User.ROLE_USER);
        u.setStatus(User.STATUS_ACTIVE);
        return u;
    }

    private static LoginResponse sampleLoginResponse(Long userId, String username) {
        return new LoginResponse("access", "refresh", "Bearer", 1800,
                new LoginUserResponse(userId, username, username, null, User.ROLE_USER, List.of()),
                false, null, 0, false, null, false);
    }

    @Test
    void rejectsAuthorizeAndCallbackWhenDisabled() {
        properties.setEnabled(false);

        assertThat(service.listProviders()).singleElement()
                .satisfies(p -> {
                    assertThat(p.provider()).isEqualTo(OAuthProviders.GITHUB);
                    assertThat(p.enabled()).isFalse();
                });

        assertThatThrownBy(() -> service.buildGitHubLoginAuthorizeUrl(IP))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        assertThatThrownBy(() -> service.handleGitHubLoginCallback(new OAuthCallbackRequest("c", "s"), IP, UA, DEVICE_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
    }

    @Test
    void buildsAuthorizeUrlWithPkceAndConsumesStateOnceOnExistingUserLogin() {
        OAuthAuthorizeResponse authResp = service.buildGitHubLoginAuthorizeUrl(IP);
        assertThat(authResp.authorizeUrl())
                .contains("client_id=client-id-1")
                .contains("state=" + authResp.state())
                .contains("code_challenge=")
                .contains("code_challenge_method=S256");

        GitHubUserProfile profile = new GitHubUserProfile(
                "10086", "octo-dev", "Octo", "https://avatars.githubusercontent.com/u/10086", "hi", "octo@example.com");
        when(gitHubClient.fetchUserProfile(eq("code-ok"), eq(properties.getRedirectUri()), anyString()))
                .thenReturn(profile);

        UserOAuthAccount binding = new UserOAuthAccount();
        binding.setId(500L);
        binding.setUserId(7L);
        binding.setProvider(OAuthProviders.GITHUB);
        binding.setProviderUserId("10086");
        binding.setProviderUsername("old-login");
        when(oauthAccountMapper.selectByProviderAndUid(OAuthProviders.GITHUB, "10086")).thenReturn(binding);

        User user = sampleUser(7L, "octo_dev", "");
        when(userService.findById(7L)).thenReturn(Optional.of(user));
        LoginResponse expected = sampleLoginResponse(7L, "octo_dev");
        when(authService.completeOAuthLogin(user, "octo_dev", "OAUTH_GITHUB", IP, UA, DEVICE_ID))
                .thenReturn(expected);

        LoginResponse actual = service.handleGitHubLoginCallback(
                new OAuthCallbackRequest("code-ok", authResp.state()), IP, UA, DEVICE_ID);

        assertThat(actual).isSameAs(expected);
        verify(oauthAccountMapper).updateById(binding);
        verify(loginRateLimiter).tryAcquire("oauth-cb-ip:" + IP, 30, Duration.ofMinutes(1));
        verify(loginRateLimiter, never()).reset("oauth-cb-ip:" + IP);

        // 重放同一 state 必须失败
        assertThatThrownBy(() -> service.handleGitHubLoginCallback(
                new OAuthCallbackRequest("code-ok", authResp.state()), IP, UA, DEVICE_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.OAUTH_AUTH_FAILED));
    }

    @Test
    void rejectsFirstLoginWhenVerifiedEmailAlreadyExistsToPreventTakeover() {
        OAuthAuthorizeResponse authResp = service.buildGitHubLoginAuthorizeUrl(IP);
        GitHubUserProfile profile = new GitHubUserProfile(
                "20001", "victim-gh", "Victim", null, null, "victim@example.com");
        when(gitHubClient.fetchUserProfile(eq("code-1"), anyString(), anyString())).thenReturn(profile);
        when(oauthAccountMapper.selectByProviderAndUid(OAuthProviders.GITHUB, "20001")).thenReturn(null);
        when(userService.existsEmail("victim@example.com")).thenReturn(true);

        assertThatThrownBy(() -> service.handleGitHubLoginCallback(
                new OAuthCallbackRequest("code-1", authResp.state()), IP, UA, DEVICE_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.OAUTH_EMAIL_CONFLICT));

        verify(provisioner, never()).provisionNewUser(anyString(), any(), anyString());
        verify(auditRecorder).record(isNull(), eq("victim@example.com"), eq(LoginAuditRecorder.FAILED),
                eq("OAUTH_EMAIL_CONFLICT"), eq(IP), eq(UA));
    }

    @Test
    void rejectsFirstLoginWithoutVerifiedEmailWhenEmailCodeRegistrationIsRequired() {
        OAuthAuthorizeResponse authResp = service.buildGitHubLoginAuthorizeUrl(IP);
        GitHubUserProfile profile = new GitHubUserProfile(
                "40001", "no-mail-dev", "No Mail", null, null, null);
        when(gitHubClient.fetchUserProfile(eq("code-no-mail"), anyString(), anyString())).thenReturn(profile);
        when(oauthAccountMapper.selectByProviderAndUid(OAuthProviders.GITHUB, "40001")).thenReturn(null);

        assertThatThrownBy(() -> service.handleGitHubLoginCallback(
                new OAuthCallbackRequest("code-no-mail", authResp.state()), IP, UA, DEVICE_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        // 没有已验证邮箱就不能建号，也不能留下绑定记录
        verify(provisioner, never()).provisionNewUser(anyString(), any(), anyString());
        verify(auditRecorder).record(isNull(), eq("github_oauth"), eq(LoginAuditRecorder.FAILED),
                eq("OAUTH_EMAIL_MISSING"), eq(IP), eq(UA));
    }

    @Test
    void allowsFirstLoginWithoutVerifiedEmailWhenEmailCodeRegistrationIsDisabled() {
        // 回滚开关：关闭验证码要求后，OAuth 建号行为回到改造前（允许无邮箱账号）
        registrationProperties.setEmailCodeRequired(false);
        OAuthAuthorizeResponse authResp = service.buildGitHubLoginAuthorizeUrl(IP);
        GitHubUserProfile profile = new GitHubUserProfile(
                "40002", "no-mail-dev", "No Mail", null, null, null);
        when(gitHubClient.fetchUserProfile(eq("code-no-mail-2"), anyString(), anyString())).thenReturn(profile);
        when(oauthAccountMapper.selectByProviderAndUid(OAuthProviders.GITHUB, "40002")).thenReturn(null);
        when(userService.existsUsername(anyString())).thenReturn(false);
        User created = sampleUser(100L, "no_mail_dev", "");
        when(provisioner.provisionNewUser(eq(OAuthProviders.GITHUB), eq(profile), anyString())).thenReturn(created);
        LoginResponse expected = sampleLoginResponse(100L, "no_mail_dev");
        when(authService.completeOAuthLogin(created, "no_mail_dev", "OAUTH_GITHUB", IP, UA, DEVICE_ID))
                .thenReturn(expected);

        LoginResponse actual = service.handleGitHubLoginCallback(
                new OAuthCallbackRequest("code-no-mail-2", authResp.state()), IP, UA, DEVICE_ID);

        assertThat(actual).isSameAs(expected);
        verify(provisioner).provisionNewUser(eq(OAuthProviders.GITHUB), eq(profile), anyString());
    }

    @Test
    void autoProvisionsNewUserAndRetriesOnUsernameDuplicateKey() {
        OAuthAuthorizeResponse authResp = service.buildGitHubLoginAuthorizeUrl(IP);
        GitHubUserProfile profile = new GitHubUserProfile(
                "30001", "New-Dev", "New Dev", "https://avatars.githubusercontent.com/u/30001", "bio", "new@example.com");
        when(gitHubClient.fetchUserProfile(eq("code-new"), anyString(), anyString())).thenReturn(profile);
        when(oauthAccountMapper.selectByProviderAndUid(OAuthProviders.GITHUB, "30001")).thenReturn(null);
        when(userService.existsEmail("new@example.com")).thenReturn(false);
        when(userService.existsUsername(anyString())).thenReturn(false);

        User created = sampleUser(99L, "new_dev_abcd", "");
        when(provisioner.provisionNewUser(eq(OAuthProviders.GITHUB), eq(profile), anyString()))
                .thenThrow(new DuplicateKeyException("uk_username"))
                .thenReturn(created);
        LoginResponse expected = sampleLoginResponse(99L, "new_dev_abcd");
        when(authService.completeOAuthLogin(created, "new_dev_abcd", "OAUTH_GITHUB", IP, UA, DEVICE_ID))
                .thenReturn(expected);

        LoginResponse actual = service.handleGitHubLoginCallback(
                new OAuthCallbackRequest("code-new", authResp.state()), IP, UA, DEVICE_ID);

        assertThat(actual).isSameAs(expected);
        verify(provisioner, times(2)).provisionNewUser(eq(OAuthProviders.GITHUB), eq(profile), anyString());
    }

    @Test
    void rejectsBindStateUsedOnLoginEndpointAndBlocksCrossUserBindCsrf() {
        when(oauthAccountMapper.selectByUserAndProvider(10L, OAuthProviders.GITHUB)).thenReturn(null);
        OAuthAuthorizeResponse bindAuth = service.buildGitHubBindAuthorizeUrl(10L);

        // 拿 BIND 的 state 去调登录回调 → 拒绝
        assertThatThrownBy(() -> service.handleGitHubLoginCallback(
                new OAuthCallbackRequest("c", bindAuth.state()), IP, UA, DEVICE_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.OAUTH_AUTH_FAILED));

        // 另一个用户（userId=20）拿 userId=10 的 bind state → 拒绝（防 Bind CSRF）
        OAuthAuthorizeResponse bindAuth2 = service.buildGitHubBindAuthorizeUrl(10L);
        assertThatThrownBy(() -> service.bindGitHub(20L, new OAuthCallbackRequest("c", bindAuth2.state())))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.OAUTH_AUTH_FAILED));
    }

    @Test
    void bindsGitHubAndRejectsWhenGitHubAlreadyBoundToAnotherUser() {
        when(oauthAccountMapper.selectByUserAndProvider(10L, OAuthProviders.GITHUB)).thenReturn(null);
        OAuthAuthorizeResponse bindAuth = service.buildGitHubBindAuthorizeUrl(10L);

        GitHubUserProfile profile = new GitHubUserProfile(
                "777", "gh-owner", "Owner", "https://avatars.githubusercontent.com/u/777", null, null);
        when(gitHubClient.fetchUserProfile(eq("code-b"), anyString(), anyString())).thenReturn(profile);

        UserOAuthAccount takenByOther = new UserOAuthAccount();
        takenByOther.setUserId(88L);
        when(oauthAccountMapper.selectByProviderAndUid(OAuthProviders.GITHUB, "777")).thenReturn(takenByOther);

        assertThatThrownBy(() -> service.bindGitHub(10L, new OAuthCallbackRequest("code-b", bindAuth.state())))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.OAUTH_ALREADY_BOUND));

        // 换成无人绑定的 GitHub 账号 → 绑定成功
        OAuthAuthorizeResponse bindAuth2 = service.buildGitHubBindAuthorizeUrl(10L);
        when(oauthAccountMapper.selectByProviderAndUid(OAuthProviders.GITHUB, "777")).thenReturn(null);

        OAuthBindingItem item = service.bindGitHub(10L, new OAuthCallbackRequest("code-b", bindAuth2.state()));

        assertThat(item.provider()).isEqualTo(OAuthProviders.GITHUB);
        assertThat(item.providerUsername()).isEqualTo("gh-owner");
        verify(oauthAccountMapper).insert(any(UserOAuthAccount.class));
    }

    @Test
    void bindConflictUsesLockingReadToIdentifyProviderUidOwner() {
        when(userService.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "user", "User", null, "USER"));
        OAuthAuthorizeResponse bindAuth = service.buildGitHubBindAuthorizeUrl(10L);
        GitHubUserProfile profile = new GitHubUserProfile(
                "40001", "other-gh", "Other", null, null, "other@example.com");
        when(gitHubClient.fetchUserProfile(eq("code-bind"), anyString(), anyString())).thenReturn(profile);
        when(oauthAccountMapper.selectByProviderAndUid(OAuthProviders.GITHUB, "40001")).thenReturn(null);
        doThrow(new DuplicateKeyException("uk_provider_uid"))
                .when(oauthAccountMapper).insert(any(UserOAuthAccount.class));
        when(oauthAccountMapper.selectByUserAndProviderForUpdate(10L, OAuthProviders.GITHUB)).thenReturn(null);
        UserOAuthAccount other = new UserOAuthAccount();
        other.setUserId(99L);
        when(oauthAccountMapper.selectByProviderAndUidForUpdate(OAuthProviders.GITHUB, "40001"))
                .thenReturn(other);

        assertThatThrownBy(() -> service.bindGitHub(
                10L, new OAuthCallbackRequest("code-bind", bindAuth.state())))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.OAUTH_ALREADY_BOUND));
    }

    @Test
    void preventsUnbindingLastLoginMethodAndAllowsWhenPasswordSet() {
        UserOAuthAccount binding = new UserOAuthAccount();
        binding.setUserId(10L);
        binding.setProvider(OAuthProviders.GITHUB);
        binding.setCreatedAt(LocalDateTime.now());
        when(oauthAccountMapper.selectByUserAndProvider(10L, OAuthProviders.GITHUB)).thenReturn(binding);
        when(oauthAccountMapper.countOtherBindings(10L, OAuthProviders.GITHUB)).thenReturn(0);

        // 无密码且无其他 OAuth → 拒绝解绑（防锁死）
        when(userService.findById(10L)).thenReturn(Optional.of(sampleUser(10L, "gh_only", "")));
        assertThatThrownBy(() -> service.unbindGitHub(10L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(oauthAccountMapper, never()).deleteByUserAndProvider(10L, OAuthProviders.GITHUB);

        // 设置密码后 → 允许解绑
        when(userService.findById(10L)).thenReturn(Optional.of(sampleUser(10L, "gh_only", "$2a$10$hash")));
        OAuthUnbindResponse unbind = service.unbindGitHub(10L);
        assertThat(unbind.unbound()).isTrue();
        verify(oauthAccountMapper).deleteByUserAndProvider(10L, OAuthProviders.GITHUB);
    }
}

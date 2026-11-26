package com.stellarloft.identity.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.client.GitHubOAuthClient;
import com.stellarloft.identity.client.GitHubOAuthClient.GitHubUserProfile;
import com.stellarloft.identity.config.GitHubOAuthProperties;
import com.stellarloft.identity.config.RegistrationProperties;
import com.stellarloft.identity.converter.UserOAuthAccountConverter;
import com.stellarloft.identity.domain.service.OAuthProviders;
import com.stellarloft.identity.domain.service.OAuthUsernameGenerator;
import com.stellarloft.identity.domain.service.PkceUtils;
import com.stellarloft.identity.dto.OAuthCallbackRequest;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.entity.UserOAuthAccount;
import com.stellarloft.identity.map.UserOAuthAccountMapper;
import com.stellarloft.identity.service.AuthService;
import com.stellarloft.identity.service.LoginAuditRecorder;
import com.stellarloft.identity.service.OAuthAccountProvisioner;
import com.stellarloft.identity.service.OAuthService;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.support.AccountRateLimiter;
import com.stellarloft.identity.support.LoginRateLimiter;
import com.stellarloft.identity.support.OAuthStateStore;
import com.stellarloft.identity.support.OAuthStateStore.OAuthStatePayload;
import com.stellarloft.identity.support.OAuthStateStore.OAuthStatePurpose;
import com.stellarloft.identity.vo.LoginResponse;
import com.stellarloft.identity.vo.OAuthAuthorizeResponse;
import com.stellarloft.identity.vo.OAuthBindingItem;
import com.stellarloft.identity.vo.OAuthProviderStatusResponse;
import com.stellarloft.identity.vo.OAuthUnbindResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 第三方 OAuth 登录与账号绑定实现（当前支持 GitHub）。
 *
 * <p>安全基线：
 * <ul>
 *   <li>高熵一次性 {@code state} + PKCE（S256），消费即销毁，防 CSRF 与重放；</li>
 *   <li>LOGIN 与 BIND 用途严格隔离，BIND 强绑定发起人 {@code userId} 防 Bind CSRF；</li>
 *   <li>首次登录若 GitHub 已验证邮箱命中已有本地账号，拒绝静默合并（防账号接管），抛 {@code 409 / 20010}；</li>
 *   <li>解绑前强校验至少保留密码或其他第三方登录方式，防止账号被锁死；</li>
 *   <li>所有登录成功 / 失败 / 限流 / 封禁 / 2FA 挑战统一进入 {@code t_login_audit}（仅落脱敏标识）。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OAuthServiceImpl implements OAuthService {

    /** 单 IP 发起授权频控：30 次 / 1 分钟，防恶意打满 state 存储 */
    static final int AUTHORIZE_IP_LIMIT = 30;
    static final Duration AUTHORIZE_IP_WINDOW = Duration.ofMinutes(1);

    /** 单 IP 回调失败频控：30 次 / 1 分钟 */
    static final int CALLBACK_IP_LIMIT = 30;
    static final Duration CALLBACK_IP_WINDOW = Duration.ofMinutes(1);

    /** 已登录用户发起绑定频控：10 次 / 1 小时 */
    static final int BIND_USER_LIMIT = 10;
    static final Duration BIND_USER_WINDOW = Duration.ofHours(1);

    /** 自动建号用户名唯一性预查与并发重试次数上限 */
    private static final int USERNAME_PRECHECK_ATTEMPTS = 5;
    private static final int PROVISION_RETRY_ATTEMPTS = 3;

    private final GitHubOAuthProperties properties;
    private final OAuthStateStore stateStore;
    private final GitHubOAuthClient gitHubClient;
    private final UserOAuthAccountMapper oauthAccountMapper;
    private final UserService userService;
    private final OAuthAccountProvisioner provisioner;
    private final AuthService authService;
    private final LoginRateLimiter loginRateLimiter;
    private final AccountRateLimiter accountRateLimiter;
    private final LoginAuditRecorder loginAuditRecorder;
    private final RegistrationProperties registrationProperties;
    private final TransactionTemplate transactionTemplate;

    @Override
    public List<OAuthProviderStatusResponse> listProviders() {
        return List.of(new OAuthProviderStatusResponse(OAuthProviders.GITHUB, properties.isEnabled()));
    }

    @Override
    public OAuthAuthorizeResponse buildGitHubLoginAuthorizeUrl(String clientIp) {
        requireGitHubEnabled();
        String rateKey = "oauth-auth-ip:" + normalizeIp(clientIp);
        if (!accountRateLimiter.tryAcquire(rateKey, AUTHORIZE_IP_LIMIT, AUTHORIZE_IP_WINDOW)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
        return issueAuthorizeResponse(OAuthStatePurpose.LOGIN, null, properties.getRedirectUri().trim());
    }

    @Override
    public LoginResponse handleGitHubLoginCallback(OAuthCallbackRequest request,
                                                   String clientIp,
                                                   String userAgent,
                                                   String deviceId) {
        requireGitHubEnabled();
        String ip = normalizeIp(clientIp);
        String cbRateKey = "oauth-cb-ip:" + ip;
        try {
            loginRateLimiter.tryAcquire(cbRateKey, CALLBACK_IP_LIMIT, CALLBACK_IP_WINDOW);
        } catch (BizException e) {
            loginAuditRecorder.record(null, "github_oauth", LoginAuditRecorder.RATE_LIMITED,
                    "TOO_MANY_REQUESTS", ip, userAgent);
            throw e;
        }

        OAuthStatePayload payload = stateStore.consume(request.state().trim()).orElse(null);
        if (payload == null
                || !OAuthProviders.GITHUB.equals(payload.provider())
                || payload.purpose() != OAuthStatePurpose.LOGIN) {
            loginAuditRecorder.record(null, "github_oauth", LoginAuditRecorder.FAILED,
                    "OAUTH_STATE_INVALID", ip, userAgent);
            throw new BizException(ErrorCode.OAUTH_AUTH_FAILED, "授权状态无效或已过期，请重新发起登录");
        }

        GitHubUserProfile profile;
        try {
            profile = gitHubClient.fetchUserProfile(
                    request.code().trim(),
                    properties.getRedirectUri().trim(),
                    payload.codeVerifier());
        } catch (BizException e) {
            if (e.getErrorCode() == ErrorCode.OAUTH_AUTH_FAILED) {
                loginAuditRecorder.record(null, "github_oauth", LoginAuditRecorder.FAILED,
                        "OAUTH_CODE_INVALID", ip, userAgent);
            } else {
                loginAuditRecorder.record(null, "github_oauth", LoginAuditRecorder.FAILED,
                        "OAUTH_PROVIDER_ERROR", ip, userAgent);
            }
            throw e;
        }

        User user = resolveOrProvisionLoginUser(profile, ip, userAgent);
        return authService.completeOAuthLogin(user, user.getUsername(), "OAUTH_GITHUB", ip, userAgent, deviceId);
    }

    @Override
    public List<OAuthBindingItem> listBindings(Long userId) {
        return UserOAuthAccountConverter.toBindingItems(oauthAccountMapper.selectByUserId(userId));
    }

    @Override
    public OAuthAuthorizeResponse buildGitHubBindAuthorizeUrl(Long userId) {
        requireGitHubEnabled();
        userService.requireActiveUser(userId);
        if (oauthAccountMapper.selectByUserAndProvider(userId, OAuthProviders.GITHUB) != null) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号已绑定 GitHub");
        }
        if (!accountRateLimiter.tryAcquire("oauth-bind:" + userId, BIND_USER_LIMIT, BIND_USER_WINDOW)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "绑定操作过于频繁，请稍后再试");
        }
        return issueAuthorizeResponse(OAuthStatePurpose.BIND, userId, properties.effectiveBindRedirectUri());
    }

    @Override
    public OAuthBindingItem bindGitHub(Long userId, OAuthCallbackRequest request) {
        requireGitHubEnabled();
        userService.requireActiveUser(userId);

        OAuthStatePayload payload = stateStore.consume(request.state().trim()).orElse(null);
        if (payload == null
                || !OAuthProviders.GITHUB.equals(payload.provider())
                || payload.purpose() != OAuthStatePurpose.BIND
                || !userId.equals(payload.bindUserId())) {
            throw new BizException(ErrorCode.OAUTH_AUTH_FAILED, "绑定授权状态无效或已过期，请重新发起绑定");
        }
        if (oauthAccountMapper.selectByUserAndProvider(userId, OAuthProviders.GITHUB) != null) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号已绑定 GitHub");
        }

        GitHubUserProfile profile = gitHubClient.fetchUserProfile(
                request.code().trim(),
                properties.effectiveBindRedirectUri(),
                payload.codeVerifier());

        return transactionTemplate.execute(status -> {
            UserOAuthAccount existingByProvider = oauthAccountMapper.selectByProviderAndUid(
                    OAuthProviders.GITHUB, profile.providerUserId());
            if (existingByProvider != null) {
                if (userId.equals(existingByProvider.getUserId())) {
                    throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号已绑定 GitHub");
                }
                throw new BizException(ErrorCode.OAUTH_ALREADY_BOUND);
            }

            UserOAuthAccount entity = UserOAuthAccountConverter.toEntity(
                    userId, OAuthProviders.GITHUB, profile, LocalDateTime.now());
            try {
                oauthAccountMapper.insert(entity);
            } catch (DuplicateKeyException e) {
                // 同一事务内的普通 SELECT 仍读 RR 旧快照；用锁定读确认唯一键冲突的真实归属。
                if (oauthAccountMapper.selectByUserAndProviderForUpdate(userId, OAuthProviders.GITHUB) != null) {
                    throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号已绑定 GitHub");
                }
                if (oauthAccountMapper.selectByProviderAndUidForUpdate(
                        OAuthProviders.GITHUB, profile.providerUserId()) != null) {
                    throw new BizException(ErrorCode.OAUTH_ALREADY_BOUND);
                }
                throw new BizException(ErrorCode.DUPLICATE_RESOURCE, "绑定信息冲突，请重试");
            }
            log.info("用户绑定 GitHub 成功: userId={}", userId);
            return UserOAuthAccountConverter.toBindingItem(entity);
        });
    }

    @Override
    @Transactional
    public OAuthUnbindResponse unbindGitHub(Long userId) {
        userService.requireActiveUser(userId);
        User user = userService.findById(userId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND));
        UserOAuthAccount binding = oauthAccountMapper.selectByUserAndProvider(userId, OAuthProviders.GITHUB);
        if (binding == null) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "当前账号未绑定 GitHub");
        }
        boolean hasPassword = StringUtils.hasText(user.getPasswordHash());
        int otherBindings = oauthAccountMapper.countOtherBindings(userId, OAuthProviders.GITHUB);
        if (!hasPassword && otherBindings == 0) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "请先设置登录密码后再解绑 GitHub");
        }
        oauthAccountMapper.deleteByUserAndProvider(userId, OAuthProviders.GITHUB);
        log.info("用户解绑 GitHub 成功: userId={}", userId);
        return new OAuthUnbindResponse(OAuthProviders.GITHUB, true);
    }

    // ===== 内部编排 =====

    private User resolveOrProvisionLoginUser(GitHubUserProfile profile, String ip, String userAgent) {
        UserOAuthAccount binding = oauthAccountMapper.selectByProviderAndUid(
                OAuthProviders.GITHUB, profile.providerUserId());
        if (binding != null) {
            User existingUser = userService.findById(binding.getUserId())
                    .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED, "关联账号不存在或已失效"));
            refreshBindingSnapshotIfChanged(binding, profile);
            return existingUser;
        }

        // 首次 GitHub 登录：邮箱验证码注册开启时，OAuth 注册视同邮箱注册 ——
        // 没有已验证邮箱就无法证明邮箱归属，直接拒绝自动建号（而不是建一个永远缺邮箱的账号）。
        if (registrationProperties.isEmailCodeRequired() && !StringUtils.hasText(profile.verifiedEmail())) {
            loginAuditRecorder.record(null, "github_oauth", LoginAuditRecorder.FAILED,
                    "OAUTH_EMAIL_MISSING", ip, userAgent);
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED,
                    "请先在 GitHub 验证邮箱后再使用 GitHub 登录或注册");
        }

        // 首次 GitHub 登录：若已验证邮箱在本系统已被占用，拒绝静默合并（防账号接管）
        if (StringUtils.hasText(profile.verifiedEmail()) && userService.existsEmail(profile.verifiedEmail())) {
            loginAuditRecorder.record(null, profile.verifiedEmail(), LoginAuditRecorder.FAILED,
                    "OAUTH_EMAIL_CONFLICT", ip, userAgent);
            throw new BizException(ErrorCode.OAUTH_EMAIL_CONFLICT);
        }

        // 在外层非事务循环中调用 @Transactional provisionNewUser，确保并发唯一键冲突时独立回滚重试
        for (int attempt = 0; attempt < PROVISION_RETRY_ATTEMPTS; attempt++) {
            String candidateUsername = allocateUsername(profile.login(), attempt > 0);
            try {
                User created = provisioner.provisionNewUser(OAuthProviders.GITHUB, profile, candidateUsername);
                log.info("GitHub OAuth 首次登录自动注册成功: userId={}", created.getId());
                return created;
            } catch (DuplicateKeyException e) {
                UserOAuthAccount raced = oauthAccountMapper.selectByProviderAndUid(
                        OAuthProviders.GITHUB, profile.providerUserId());
                if (raced != null) {
                    return userService.findById(raced.getUserId())
                            .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED, "关联账号不存在或已失效"));
                }
                if (StringUtils.hasText(profile.verifiedEmail())
                        && userService.existsEmail(profile.verifiedEmail())) {
                    loginAuditRecorder.record(null, profile.verifiedEmail(), LoginAuditRecorder.FAILED,
                            "OAUTH_EMAIL_CONFLICT", ip, userAgent);
                    throw new BizException(ErrorCode.OAUTH_EMAIL_CONFLICT);
                }
                // 仅用户名并发撞车时继续重试
                log.debug("GitHub 自动建号用户名并发冲突，准备重试: attempt={}", attempt + 1);
            }
        }
        throw new BizException(ErrorCode.INTERNAL_ERROR, "创建账号失败，请稍后重试");
    }

    private String allocateUsername(String githubLogin, boolean forceSuffix) {
        String base = OAuthUsernameGenerator.normalizeBaseUsername(githubLogin);
        if (!forceSuffix && !userService.existsUsername(base)) {
            return base;
        }
        for (int i = 0; i < USERNAME_PRECHECK_ATTEMPTS; i++) {
            String candidate = OAuthUsernameGenerator.withRandomSuffix(base);
            if (!userService.existsUsername(candidate)) {
                return candidate;
            }
        }
        return OAuthUsernameGenerator.fallbackUsername();
    }

    private void refreshBindingSnapshotIfChanged(UserOAuthAccount binding, GitHubUserProfile profile) {
        String sanitizedAvatar = OAuthUsernameGenerator.sanitizeAvatarUrl(profile.avatarUrl());
        String newLogin = StringUtils.hasText(profile.login()) ? profile.login().trim() : null;
        String newEmail = StringUtils.hasText(profile.verifiedEmail()) ? profile.verifiedEmail() : null;
        boolean changed = !Objects.equals(binding.getProviderUsername(), newLogin)
                || !Objects.equals(binding.getProviderEmail(), newEmail)
                || !Objects.equals(binding.getProviderAvatarUrl(), sanitizedAvatar);
        if (!changed) {
            return;
        }
        binding.setProviderUsername(newLogin);
        binding.setProviderEmail(newEmail);
        binding.setProviderAvatarUrl(sanitizedAvatar);
        binding.setUpdatedAt(LocalDateTime.now());
        oauthAccountMapper.updateById(binding);
    }

    private OAuthAuthorizeResponse issueAuthorizeResponse(OAuthStatePurpose purpose,
                                                          Long bindUserId,
                                                          String redirectUri) {
        String state = PkceUtils.generateState();
        String codeVerifier = PkceUtils.generateCodeVerifier();
        String codeChallenge = PkceUtils.s256Challenge(codeVerifier);
        Duration ttl = properties.effectiveStateTtl();

        stateStore.save(state, new OAuthStatePayload(OAuthProviders.GITHUB, purpose, bindUserId, codeVerifier), ttl);

        String authorizeUrl = UriComponentsBuilder.fromUriString(properties.getAuthorizeUri().trim())
                .queryParam("client_id", properties.getClientId().trim())
                .queryParam("redirect_uri", redirectUri)
                .queryParam("scope", properties.getScope().trim())
                .queryParam("state", state)
                .queryParam("code_challenge", codeChallenge)
                .queryParam("code_challenge_method", "S256")
                .build()
                .encode()
                .toUriString();

        return new OAuthAuthorizeResponse(
                OAuthProviders.GITHUB,
                authorizeUrl,
                state,
                (int) ttl.toSeconds());
    }

    private void requireGitHubEnabled() {
        if (!properties.isEnabled()) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "GitHub 登录暂未启用");
        }
    }

    private static String normalizeIp(String ip) {
        return StringUtils.hasText(ip) ? ip.trim() : "unknown";
    }
}

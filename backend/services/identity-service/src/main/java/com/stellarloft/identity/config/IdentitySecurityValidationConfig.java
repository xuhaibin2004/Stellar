package com.stellarloft.identity.config;

import com.stellarloft.security.InternalTokenGuard;
import com.stellarloft.security.SecurityProfiles;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

/**
 * 非 dev 环境启动强校验（identity 自有密钥）。
 *
 * <p>为什么需要：{@code application-dev.yml} 里带了仓库公开的兜底 JWT secret，
 * 一旦生产漏配 profile 就会以 dev 身份运行；TOTP 密钥留空还会静默退回由 JWT secret 派生
 * （轮换 JWT 密钥 = 全站已启用 2FA 用户的种子永久不可解密）。
 *
 * <p>错误信息只给「缺哪个环境变量」，绝不回显密钥值。作为独立 {@code @Configuration}
 * 注册，不影响其它切片测试。
 */
@Configuration
@RequiredArgsConstructor
public class IdentitySecurityValidationConfig {

    private final Environment environment;

    @Value("${stellar.internal.token:}")
    private String internalToken;

    @Value("${stellar.security.totp-key:}")
    private String totpKey;

    @Value("${stellar.oauth.github.enabled:false}")
    private boolean githubOAuthEnabled;

    @Value("${stellar.oauth.github.client-id:}")
    private String githubOAuthClientId;

    @Value("${stellar.oauth.github.client-secret:}")
    private String githubOAuthClientSecret;

    @Value("${stellar.oauth.github.redirect-uri:}")
    private String githubOAuthRedirectUri;

    @PostConstruct
    void validateSecretsInNonDev() {
        validateGitHubOAuthConfig();
        if (SecurityProfiles.isDevOnly(environment)) {
            return;
        }
        InternalTokenGuard.assertConfiguredOutsideDev(environment, internalToken);
        if (!StringUtils.hasText(totpKey)) {
            throw new IllegalStateException(
                    "非 dev 环境必须配置独立的 stellar.security.totp-key（环境变量 STELLAR_TOTP_KEY）："
                            + "留空会退回由 JWT secret 派生，轮换 JWT 密钥将导致全部 2FA 种子不可解密");
        }
    }

    /** 启用 GitHub OAuth 时无论哪个 profile 都必须配置完整凭据（错误信息不回显密钥） */
    private void validateGitHubOAuthConfig() {
        if (!githubOAuthEnabled) {
            return;
        }
        if (!StringUtils.hasText(githubOAuthClientId)) {
            throw new IllegalStateException(
                    "已启用 GitHub OAuth（stellar.oauth.github.enabled=true），必须配置 stellar.oauth.github.client-id"
                            + "（环境变量 STELLAR_OAUTH_GITHUB_CLIENT_ID）");
        }
        if (!StringUtils.hasText(githubOAuthClientSecret)) {
            throw new IllegalStateException(
                    "已启用 GitHub OAuth（stellar.oauth.github.enabled=true），必须配置 stellar.oauth.github.client-secret"
                            + "（环境变量 STELLAR_OAUTH_GITHUB_CLIENT_SECRET）");
        }
        if (!StringUtils.hasText(githubOAuthRedirectUri)) {
            throw new IllegalStateException(
                    "已启用 GitHub OAuth（stellar.oauth.github.enabled=true），必须配置 stellar.oauth.github.redirect-uri"
                            + "（环境变量 STELLAR_OAUTH_GITHUB_REDIRECT_URI）");
        }
    }
}

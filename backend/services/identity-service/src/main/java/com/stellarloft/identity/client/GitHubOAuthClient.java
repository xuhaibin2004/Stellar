package com.stellarloft.identity.client;

/**
 * GitHub OAuth 2.0 远端交互抽象（code 换 token + 拉取用户资料与已验证邮箱）。
 *
 * <p>隔离 HTTP 细节，便于单元测试使用 Mock 验证登录与绑定编排，避免在单测中访问外网。
 */
public interface GitHubOAuthClient {

    /**
     * 用 GitHub 回调授权码换取用户资料（含已验证邮箱，可能为 null）。
     *
     * @param code         GitHub 回跳的一次性授权码
     * @param redirectUri  发起授权时使用的 redirect_uri（必须完全一致）
     * @param codeVerifier 发起授权时生成的 PKCE code_verifier
     * @return GitHub 用户资料快照
     */
    GitHubUserProfile fetchUserProfile(String code, String redirectUri, String codeVerifier);

    /** GitHub 用户资料快照（不含 access_token，不持久化凭证） */
    record GitHubUserProfile(
            String providerUserId,
            String login,
            String name,
            String avatarUrl,
            String bio,
            String verifiedEmail) {
    }
}

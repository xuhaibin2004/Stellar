package com.stellarloft.identity.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.time.Duration;

/**
 * GitHub 第三方 OAuth 2.0 登录配置。
 *
 * <p>默认 {@code enabled=false}，不影响未配置 GitHub 凭据的既有部署与单测。
 * 启用后 {@link IdentitySecurityValidationConfig} 会在启动阶段强制校验必填凭据。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.oauth.github")
public class GitHubOAuthProperties {

    /** 总开关：false 时对外拒绝 GitHub 授权与回调 */
    private boolean enabled = false;

    /** GitHub OAuth App Client ID */
    private String clientId = "";

    /** GitHub OAuth App Client Secret（严禁写入日志） */
    private String clientSecret = "";

    /** 登录回调地址（前端接收 code/state 的页面 URL，必须与 GitHub OAuth App 配置一致） */
    private String redirectUri = "http://localhost:5173/oauth/github/callback";

    /** 已登录用户绑定回调地址；留空时自动回退复用 {@link #redirectUri} */
    private String bindRedirectUri = "";

    /** GitHub 授权页地址（可配置便于测试或对接 GitHub Enterprise） */
    private String authorizeUri = "https://github.com/login/oauth/authorize";

    /** GitHub 换取 access_token 地址 */
    private String tokenUri = "https://github.com/login/oauth/access_token";

    /** GitHub REST API 根地址 */
    private String apiBaseUri = "https://api.github.com";

    /** 申请权限范围：最小化原则，仅读取公开资料与邮箱 */
    private String scope = "read:user user:email";

    /** 一次性 state 有效期（分钟） */
    private int stateTtlMinutes = 5;

    /** 访问 GitHub 服务的连接超时 */
    private Duration connectTimeout = Duration.ofSeconds(5);

    /** 访问 GitHub 服务的读取超时 */
    private Duration readTimeout = Duration.ofSeconds(10);

    /** 绑定流程实际使用的 redirect_uri：优先 bindRedirectUri，留空回退 redirectUri */
    public String effectiveBindRedirectUri() {
        return StringUtils.hasText(bindRedirectUri) ? bindRedirectUri.trim() : redirectUri.trim();
    }

    /** state 有效期，防配置 0 或负数 */
    public Duration effectiveStateTtl() {
        int minutes = stateTtlMinutes > 0 ? stateTtlMinutes : 5;
        return Duration.ofMinutes(minutes);
    }
}

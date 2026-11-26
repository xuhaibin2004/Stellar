package com.stellarloft.identity.service;

import com.stellarloft.identity.dto.OAuthCallbackRequest;
import com.stellarloft.identity.vo.LoginResponse;
import com.stellarloft.identity.vo.OAuthAuthorizeResponse;
import com.stellarloft.identity.vo.OAuthBindingItem;
import com.stellarloft.identity.vo.OAuthProviderStatusResponse;
import com.stellarloft.identity.vo.OAuthUnbindResponse;

import java.util.List;

/**
 * 第三方 OAuth 登录与账号绑定服务。
 */
public interface OAuthService {

    /** 查询受支持的第三方登录平台开关状态 */
    List<OAuthProviderStatusResponse> listProviders();

    /** 生成 GitHub 登录授权地址（带一次性防 CSRF state 与 PKCE S256 挑战） */
    OAuthAuthorizeResponse buildGitHubLoginAuthorizeUrl(String clientIp);

    /** GitHub 登录回调交换：消费 state → 换取资料 → 定位/自动建号 → 复用统一登录态签发与 2FA 编排 */
    LoginResponse handleGitHubLoginCallback(OAuthCallbackRequest request,
                                            String clientIp,
                                            String userAgent,
                                            String deviceId);

    /** 查询指定用户已绑定的第三方 OAuth 账号列表 */
    List<OAuthBindingItem> listBindings(Long userId);

    /** 生成当前登录用户绑定 GitHub 的授权地址（state 绑定当前 userId 防 Bind CSRF） */
    OAuthAuthorizeResponse buildGitHubBindAuthorizeUrl(Long userId);

    /** 完成当前登录用户与 GitHub 账号的绑定 */
    OAuthBindingItem bindGitHub(Long userId, OAuthCallbackRequest request);

    /** 解绑当前登录用户的 GitHub 账号（至少保留本地密码或其他第三方登录，防锁死） */
    OAuthUnbindResponse unbindGitHub(Long userId);
}

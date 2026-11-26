package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.util.IpUtils;
import com.stellarloft.identity.dto.OAuthCallbackRequest;
import com.stellarloft.identity.service.OAuthService;
import com.stellarloft.identity.vo.LoginResponse;
import com.stellarloft.identity.vo.OAuthAuthorizeResponse;
import com.stellarloft.identity.vo.OAuthProviderStatusResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 第三方 OAuth 公开登录接口（前端回调交换模式）。
 *
 * <p>权限口径：全部由 {@code SecurityConfig} 显式 permitAll；
 * callback 接受可选 {@code X-Device-Id}（与 {@code AuthController} 同口径），返回标准 {@link LoginResponse}。
 */
@Tag(name = "认证", description = "第三方 OAuth 登录（GitHub）")
@RestController
@RequestMapping("/api/auth/oauth")
@RequiredArgsConstructor
public class OAuthController {

    private final OAuthService oauthService;

    @Operation(summary = "查询第三方登录开关", description = "公开；返回当前服务端支持的第三方登录平台及启用状态")
    @GetMapping("/providers")
    public ApiResponse<List<OAuthProviderStatusResponse>> providers() {
        return ApiResponse.ok(oauthService.listProviders());
    }

    @Operation(summary = "获取 GitHub 登录授权地址",
            description = "公开；生成一次性防 CSRF state 与 PKCE S256 挑战，返回前端跳转用的 GitHub 授权 URL")
    @GetMapping("/github/authorize")
    public ApiResponse<OAuthAuthorizeResponse> authorizeGitHub(HttpServletRequest httpRequest) {
        return ApiResponse.ok(oauthService.buildGitHubLoginAuthorizeUrl(IpUtils.getClientIp(httpRequest)));
    }

    @Operation(summary = "GitHub 登录回调交换",
            description = "公开；前端收到 GitHub 回调的 code 与 state 后提交本接口，换取与密码登录一致的 LoginResponse（兼容 2FA）")
    @PostMapping("/github/callback")
    public ApiResponse<LoginResponse> callbackGitHub(
            @Valid @RequestBody OAuthCallbackRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(oauthService.handleGitHubLoginCallback(
                request,
                IpUtils.getClientIp(httpRequest),
                httpRequest.getHeader(HttpHeaders.USER_AGENT),
                deviceId(httpRequest)));
    }

    /** X-Device-Id：可选、trim、最长 64；与 AuthController 保持同一口径 */
    private static String deviceId(HttpServletRequest request) {
        String value = request.getHeader("X-Device-Id");
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }
}

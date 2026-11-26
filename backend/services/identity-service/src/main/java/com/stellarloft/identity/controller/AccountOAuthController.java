package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.dto.OAuthCallbackRequest;
import com.stellarloft.identity.service.OAuthService;
import com.stellarloft.identity.vo.OAuthAuthorizeResponse;
import com.stellarloft.identity.vo.OAuthBindingItem;
import com.stellarloft.identity.vo.OAuthUnbindResponse;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 账号安全：第三方 OAuth 账号绑定与解绑接口（全部需登录）。
 *
 * <p>位于 {@code /api/account/**} 下，由 {@code SecurityConfig} 统一强制鉴权；只操作本人绑定关系。
 */
@Tag(name = "账号安全", description = "第三方 OAuth 账号查看 / 绑定 / 解绑")
@Validated
@RestController
@RequestMapping("/api/account/oauth")
@RequiredArgsConstructor
public class AccountOAuthController {

    private final OAuthService oauthService;

    @Operation(summary = "查询已绑定的第三方账号", description = "需登录；返回当前用户已绑定的第三方平台列表")
    @GetMapping("/bindings")
    public ApiResponse<List<OAuthBindingItem>> bindings(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(oauthService.listBindings(currentUser.userId()));
    }

    @Operation(summary = "获取绑定 GitHub 的授权地址",
            description = "需登录；签发绑定当前用户 ID 的一次性 state，防 Bind CSRF")
    @GetMapping("/github/authorize")
    public ApiResponse<OAuthAuthorizeResponse> authorizeBindGitHub(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(oauthService.buildGitHubBindAuthorizeUrl(currentUser.userId()));
    }

    @Operation(summary = "确认绑定 GitHub",
            description = "需登录；用回调 code + state 完成绑定；该 GitHub 已被他人绑定返回 409/20009")
    @PostMapping("/github/bind")
    public ApiResponse<OAuthBindingItem> bindGitHub(
            @Valid @RequestBody OAuthCallbackRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(oauthService.bindGitHub(currentUser.userId(), request));
    }

    @Operation(summary = "解绑 GitHub",
            description = "需登录；解绑前强制校验至少保留本地密码或其他第三方登录方式，防止账号被锁死")
    @DeleteMapping("/github")
    public ApiResponse<OAuthUnbindResponse> unbindGitHub(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(oauthService.unbindGitHub(currentUser.userId()));
    }
}

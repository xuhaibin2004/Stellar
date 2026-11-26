package com.stellarloft.identity.controller;

import com.stellarloft.identity.vo.AccountSessionListResponse;
import com.stellarloft.identity.vo.RevokeAllSessionsResponse;
import com.stellarloft.identity.vo.SessionRevokeResponse;
import com.stellarloft.identity.service.AccountSessionService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 登录设备接口（154–156）：需登录；只操作自己的活跃 refresh token 行。
 * X-Device-Id 是可选请求头，只用于「当前设备」标记与「下线其他设备」，不是认证凭证。
 */
@Tag(name = "账号安全", description = "两步验证 / 登录设备")
@Validated
@RestController
@RequestMapping("/api/account/sessions")
@RequiredArgsConstructor
public class AccountSessionController {

    private final AccountSessionService accountSessionService;

    @Operation(summary = "登录设备列表",
            description = "需登录；只列未吊销且未过期的 refresh token；X-Device-Id 标记当前设备")
    @GetMapping
    public ApiResponse<AccountSessionListResponse> list(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestHeader(value = "X-Device-Id", required = false) String deviceId) {
        return ApiResponse.ok(accountSessionService.list(currentUser.userId(), deviceId));
    }

    @Operation(summary = "下线指定设备",
            description = "需登录；只能下线自己的活跃会话；不存在 / 已下线 404/20004")
    @DeleteMapping("/{id}")
    public ApiResponse<SessionRevokeResponse> revoke(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestHeader(value = "X-Device-Id", required = false) String deviceId) {
        return ApiResponse.ok(accountSessionService.revoke(currentUser.userId(), id, deviceId));
    }

    @Operation(summary = "下线其他设备",
            description = "需登录；保留 X-Device-Id 对应会话；无 header 时下线全部")
    @DeleteMapping
    public ApiResponse<RevokeAllSessionsResponse> revokeOthers(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @RequestHeader(value = "X-Device-Id", required = false) String deviceId) {
        return ApiResponse.ok(accountSessionService.revokeOthers(currentUser.userId(), deviceId));
    }
}
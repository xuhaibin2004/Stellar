package com.stellarloft.identity.controller;

import com.stellarloft.identity.vo.AccountSecurityAdminViewResponse;
import com.stellarloft.identity.vo.AdminForceLogoutResponse;
import com.stellarloft.identity.dto.AdminRequiredToggleRequest;
import com.stellarloft.identity.vo.AdminRequiredToggleResponse;
import com.stellarloft.identity.vo.AdminResetTwoFactorResponse;
import com.stellarloft.identity.service.AccountSecurityAdminService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.identity.config.SecurityConfig;

/**
 * 管理员账号安全视图（200–203）：查看用户 2FA 与会话状态 / 重置 2FA / 强制开关 / 强制下线。
 * URL 级由 SecurityConfig 既有 /api/admin/** 规则覆盖（MODERATOR / ADMIN 进门），
 * 方法级 ADMIN 再做第二道防线；自操作守卫与目标校验在 Service 内。
 * 视图列表邮箱一律不返回（零 PII 扩散口径）。
 */
@Tag(name = "账号-管理安全", description = "用户 2FA 与会话管理（仅 ADMIN）")
@Validated
@RestController
@RequestMapping("/api/admin/users/{userId}/security")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AccountSecurityAdminController {

    private final AccountSecurityAdminService accountSecurityAdminService;

    @Operation(summary = "安全视图",
            description = "只读：2FA 启用态与启用时间 / 是否被强制 / 剩余恢复码 / 活跃会话数 / 邮箱验证态 / 账号状态；"
                    + "不含 email / phone；目标不存在或已注销 404/20004")
    @GetMapping
    public ApiResponse<AccountSecurityAdminViewResponse> view(
            @PathVariable("userId") @Positive(message = "用户 ID 不合法") Long userId) {
        return ApiResponse.ok(accountSecurityAdminService.view(userId));
    }

    @Operation(summary = "重置两步验证",
            description = "清空种子 / 启用态 / 最近时间步并删除全部恢复码，发 SECURITY 邮件；不动强制标记"
                    + "（被强制的用户下次登录重新走注册闭环）；对自己 400/10001；无可重置 409/20005")
    @PostMapping("/2fa/reset")
    public ApiResponse<AdminResetTwoFactorResponse> resetTwoFactor(
            @PathVariable("userId") @Positive(message = "用户 ID 不合法") Long userId,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(accountSecurityAdminService.resetTwoFactor(currentUser.userId(), userId));
    }

    @Operation(summary = "强制两步验证开关",
            description = "required=true 开启（下次登录须先完成注册），false 撤销；幂等重复 changed=false（审计仍写）；"
                    + "开启发 SECURITY 邮件，撤销不发")
    @PutMapping("/2fa/required")
    public ApiResponse<AdminRequiredToggleResponse> setRequired(
            @PathVariable("userId") @Positive(message = "用户 ID 不合法") Long userId,
            @Valid @RequestBody AdminRequiredToggleRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(accountSecurityAdminService.setRequired(
                currentUser.userId(), userId, request.required()));
    }

    @Operation(summary = "强制下线",
            description = "吊销全部刷新令牌（改密 / 注销同款吊销语义），返回吊销条数（0 条合法）并发 SECURITY 邮件；"
                    + "对自己 400/10001")
    @PostMapping("/force-logout")
    public ApiResponse<AdminForceLogoutResponse> forceLogout(
            @PathVariable("userId") @Positive(message = "用户 ID 不合法") Long userId,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(accountSecurityAdminService.forceLogout(currentUser.userId(), userId));
    }
}

package com.stellarloft.identity.controller;

import com.stellarloft.identity.vo.AccountSecurityResponse;
import com.stellarloft.identity.dto.ChangeEmailRequest;
import com.stellarloft.identity.vo.EmailConfirmInfoResponse;
import com.stellarloft.identity.dto.EmailConfirmRequest;
import com.stellarloft.identity.vo.EmailConfirmResponse;
import com.stellarloft.identity.vo.EmailVerificationResponse;
import com.stellarloft.identity.service.AccountSecurityService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.identity.config.SecurityConfig;

/**
 * 账号安全接口（140–144）：安全状态 / 邮箱验证 / 换绑 / 确认信息与确认。
 *
 * <p>权限口径：140–142 需登录（只认 @AuthenticationPrincipal）；
 * 143/144 公开（token 是唯一凭证），SecurityConfig 的 permitAll 声明在 /api/account/** 之前。
 */
@Tag(name = "账号安全", description = "邮箱验证 / 换绑 / 找回密码")
@Validated
@RestController
@RequestMapping("/api/account")
@RequiredArgsConstructor
public class AccountSecurityController {

    private final AccountSecurityService accountSecurityService;

    @Operation(summary = "读取账号安全状态",
            description = "需登录；返回当前邮箱、验证状态、待确认的新邮箱（脱敏）")
    @GetMapping("/security")
    public ApiResponse<AccountSecurityResponse> security(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(accountSecurityService.getSecurity(currentUser.userId()));
    }

    @Operation(summary = "发送邮箱验证邮件",
            description = "需登录；无邮箱 400/10001、已验证 409/20005、60 秒内重复或超 5 封/小时 → 429/30002")
    @PostMapping("/email/verification")
    public ApiResponse<EmailVerificationResponse> requestVerification(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(accountSecurityService.requestEmailVerification(currentUser.userId()));
    }

    @Operation(summary = "发起邮箱换绑 / 绑定",
            description = "需登录；要求当前密码；确认邮件发到新邮箱；新邮箱已占用 409/20002")
    @PostMapping("/email/change")
    public ApiResponse<EmailVerificationResponse> requestChange(
            @Valid @RequestBody ChangeEmailRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(accountSecurityService.requestEmailChange(currentUser.userId(), request));
    }

    @Operation(summary = "读取邮箱确认信息",
            description = "公开；token 无效 / 过期 / 已用都返回 200 + valid=false，不抛 404；GET 只读")
    @GetMapping("/email/confirm")
    public ApiResponse<EmailConfirmInfoResponse> confirmInfo(
            @RequestParam(name = "token", required = false) String token) {
        return ApiResponse.ok(accountSecurityService.getEmailConfirm(token));
    }

    @Operation(summary = "确认邮箱验证 / 换绑",
            description = "公开；token 一次性；换绑成功会改 email 并给旧邮箱发通知")
    @PostMapping("/email/confirm")
    public ApiResponse<EmailConfirmResponse> confirm(
            @Valid @RequestBody EmailConfirmRequest request) {
        return ApiResponse.ok(accountSecurityService.confirmEmail(request.token()));
    }
}

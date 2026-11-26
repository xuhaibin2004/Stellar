package com.stellarloft.identity.controller;

import com.stellarloft.identity.vo.AccountDeletionConfirmInfoResponse;
import com.stellarloft.identity.dto.AccountDeletionConfirmRequest;
import com.stellarloft.identity.vo.AccountDeletionConfirmResponse;
import com.stellarloft.identity.dto.AccountDeletionRequestRequest;
import com.stellarloft.identity.vo.AccountDeletionRequestResponse;
import com.stellarloft.identity.vo.AccountDeletionStatusResponse;
import com.stellarloft.identity.service.AccountDeletionService;
import com.stellarloft.common.api.ApiResponse;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账号注销接口（185–189）。185–187 需登录，188/189 公开（token 自证）。
 * 注销确认即最终生效；导出先发起，成功响应只引导用户使用独立导出功能。
 */
@Tag(name = "账号-注销", description = "注销请求 / 状态 / 取消 / 确认")
@Validated
@RestController
@RequestMapping("/api/account/deletion")
@RequiredArgsConstructor
public class AccountDeletionController {

    private final AccountDeletionService deletionService;

    @Operation(summary = "请求注销", description = "需登录；密码 + 可选两步验证；确认邮件发到当前邮箱")
    @PostMapping
    public ApiResponse<AccountDeletionRequestResponse> request(
            @AuthenticationPrincipal AuthPrincipal currentUser,
            @Valid @RequestBody AccountDeletionRequestRequest request) {
        return ApiResponse.ok(deletionService.request(currentUser.userId(), request));
    }

    @Operation(summary = "补发注销确认邮件", description = "需登录；作废旧 pending 并签发新令牌，失败返回 FAILED")
    @PostMapping("/resend")
    public ApiResponse<AccountDeletionRequestResponse> resend(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(deletionService.resend(currentUser.userId()));
    }

    @Operation(summary = "读取注销状态", description = "需登录；无 pending 返回 false")
    @GetMapping
    public ApiResponse<AccountDeletionStatusResponse> status(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(deletionService.status(currentUser.userId()));
    }

    @Operation(summary = "取消注销", description = "需登录；无 pending 也幂等成功")
    @DeleteMapping
    public ApiResponse<Void> cancel(@AuthenticationPrincipal AuthPrincipal currentUser) {
        deletionService.cancel(currentUser.userId());
        return ApiResponse.ok();
    }

    @Operation(summary = "读取注销确认信息", description = "公开；无效 / 过期 / 已用返回 200 + valid=false")
    @GetMapping("/confirm")
    public ApiResponse<AccountDeletionConfirmInfoResponse> confirmInfo(
            @RequestParam(name = "token", required = false) String token) {
        return ApiResponse.ok(deletionService.confirmInfo(token));
    }

    @Operation(summary = "确认注销", description = "公开；一次性消费 token，成功后全部会话失效")
    @PostMapping("/confirm")
    public ApiResponse<AccountDeletionConfirmResponse> confirm(
            @Valid @RequestBody AccountDeletionConfirmRequest request) {
        return ApiResponse.ok(deletionService.confirm(request.token()));
    }
}
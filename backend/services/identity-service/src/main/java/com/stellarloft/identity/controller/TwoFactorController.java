package com.stellarloft.identity.controller;

import com.stellarloft.identity.vo.RecoveryCodesResponse;
import com.stellarloft.identity.dto.TwoFactorCodeRequest;
import com.stellarloft.identity.dto.TwoFactorDisableRequest;
import com.stellarloft.identity.vo.TwoFactorDisableResponse;
import com.stellarloft.identity.vo.TwoFactorEnableResponse;
import com.stellarloft.identity.vo.TwoFactorSetupResponse;
import com.stellarloft.identity.api.TwoFactorService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.identity.domain.service.Base32;

/**
 * 两步验证接口（150–153）：需登录；只认 @AuthenticationPrincipal，请求体没有 userId。
 * 152 / 153 的 code 可以是 6 位 TOTP 或 XXXX-XXXX-XXXX-XXXX 恢复码。
 */
@Tag(name = "账号安全", description = "两步验证 / 登录设备")
@Validated
@RestController
@RequestMapping("/api/account/2fa")
@RequiredArgsConstructor
public class TwoFactorController {

    private final TwoFactorService twoFactorService;

    @Operation(summary = "生成两步验证待启用种子",
            description = "需登录；返回一次性 Base32 密钥与 otpauth URI；已启用 409/20005；5 次/小时")
    @PostMapping("/setup")
    public ApiResponse<TwoFactorSetupResponse> setup(
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(twoFactorService.setup(currentUser.userId()));
    }

    @Operation(summary = "确认启用两步验证",
            description = "需登录；6 位 TOTP 码；成功返回 10 个恢复码（仅此一次）")
    @PostMapping("/enable")
    public ApiResponse<TwoFactorEnableResponse> enable(
            @Valid @RequestBody TwoFactorCodeRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(twoFactorService.enable(currentUser.userId(), request.code()));
    }

    @Operation(summary = "关闭两步验证",
            description = "需登录；当前密码 + TOTP / 恢复码；成功清空种子与恢复码")
    @PostMapping("/disable")
    public ApiResponse<TwoFactorDisableResponse> disable(
            @Valid @RequestBody TwoFactorDisableRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(twoFactorService.disable(
                currentUser.userId(), request.password(), request.code()));
    }

    @Operation(summary = "重新生成恢复码",
            description = "需登录；当前密码 + TOTP / 恢复码；旧未使用码全部失效")
    @PostMapping("/recovery-codes")
    public ApiResponse<RecoveryCodesResponse> regenerateRecoveryCodes(
            @Valid @RequestBody TwoFactorDisableRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(twoFactorService.regenerateRecoveryCodes(
                currentUser.userId(), request.password(), request.code()));
    }
}

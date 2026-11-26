package com.stellarloft.identity.controller;

import com.stellarloft.identity.dto.ChangePasswordRequest;
import com.stellarloft.identity.vo.ChangePasswordResponse;
import com.stellarloft.identity.dto.ForgotPasswordRequest;
import com.stellarloft.identity.vo.ForgotPasswordResponse;
import com.stellarloft.identity.vo.ResetInfoResponse;
import com.stellarloft.identity.dto.ResetPasswordRequest;
import com.stellarloft.identity.dto.SetPasswordRequest;
import com.stellarloft.identity.vo.ResetPasswordResponse;
import com.stellarloft.identity.vo.SetPasswordResponse;
import com.stellarloft.identity.service.AccountPasswordService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.util.IpUtils;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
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

/**
 * 账号安全接口（145–148）：找回密码 / 重置信息 / 重置 / 修改密码。
 *
 * <p>权限口径：145–147 公开（token 自证或防枚举恒 200）；148 需登录。
 * clientIp 统一走 {@link IpUtils}：网关已剥离并重写 X-Forwarded-For，
 * 与 {@code AuthController} 的登录限流保持同一口径（此前这里只读 getRemoteAddr，
 * 在网关后会导致所有用户共享同一个内网 IP 而互相连坐限流）。
 */
@Tag(name = "账号安全", description = "邮箱验证 / 换绑 / 找回密码")
@Validated
@RestController
@RequestMapping("/api/account/password")
@RequiredArgsConstructor
public class AccountPasswordController {

    private final AccountPasswordService accountPasswordService;

    @Operation(summary = "申请密码重置",
            description = "公开；无论邮箱是否存在都返回 accepted=true；邮箱 3 封/小时、IP 10 次/小时")
    @PostMapping("/forgot")
    public ApiResponse<ForgotPasswordResponse> forgot(
            @Valid @RequestBody ForgotPasswordRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(accountPasswordService.forgot(request, clientIp(httpRequest)));
    }

    @Operation(summary = "读取重置链接信息",
            description = "公开；invalid 也返回 200 + valid=false；GET 只读")
    @GetMapping("/reset")
    public ApiResponse<ResetInfoResponse> resetInfo(
            @RequestParam(name = "token", required = false) String token) {
        return ApiResponse.ok(accountPasswordService.getResetInfo(token));
    }

    @Operation(summary = "重置密码",
            description = "公开；一次性 token；成功吊销全部 refresh token 并通知当前邮箱")
    @PostMapping("/reset")
    public ApiResponse<ResetPasswordResponse> reset(
            @Valid @RequestBody ResetPasswordRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(accountPasswordService.reset(request, clientIp(httpRequest)));
    }

    @Operation(summary = "修改密码",
            description = "需登录；要求当前密码；成功后全部 refresh token 失效，前端需重新登录")
    @PostMapping
    public ApiResponse<ChangePasswordResponse> change(
            @Valid @RequestBody ChangePasswordRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(accountPasswordService.change(currentUser.userId(), request));
    }

    @Operation(summary = "设置初始登录密码",
            description = "需登录；仅限尚未设置密码的第三方 OAuth 注册账号使用；已设置密码返回 409/20005")
    @PostMapping("/set")
    public ApiResponse<SetPasswordResponse> setInitialPassword(
            @Valid @RequestBody SetPasswordRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(accountPasswordService.setInitialPassword(currentUser.userId(), request));
    }

    private static String clientIp(HttpServletRequest request) {
        // 与登录限流同口径：只信任网关清洗后的 XFF，形态不合法时 IpUtils 自动回退 getRemoteAddr
        return IpUtils.getClientIp(request);
    }
}
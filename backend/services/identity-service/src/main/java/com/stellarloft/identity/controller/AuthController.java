package com.stellarloft.identity.controller;

import com.stellarloft.identity.vo.TwoFactorSetupResponse;
import com.stellarloft.identity.dto.LoginRequest;
import com.stellarloft.identity.vo.LoginResponse;
import com.stellarloft.identity.dto.LogoutRequest;
import com.stellarloft.identity.dto.RefreshRequest;
import com.stellarloft.identity.dto.RegisterEmailCodeRequest;
import com.stellarloft.identity.dto.RegisterRequest;
import com.stellarloft.identity.vo.RegisterEmailCodeResponse;
import com.stellarloft.identity.vo.RegisterResponse;
import com.stellarloft.identity.dto.TwoFactorEnrollEnableRequest;
import com.stellarloft.identity.vo.TwoFactorEnrollEnableResponse;
import com.stellarloft.identity.dto.TwoFactorEnrollSetupRequest;
import com.stellarloft.identity.dto.TwoFactorVerifyRequest;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.util.IpUtils;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.identity.service.AuthService;
import com.stellarloft.identity.service.RegistrationService;

/**
 * 认证接口。Controller 只做参数接收/校验与组装，业务逻辑全部在 AuthService。
 * 149 两步验证登录为公开接口（挑战令牌是唯一凭证）；login / refresh 接受可选 X-Device-Id。
 */
@Tag(name = "认证", description = "注册 / 登录 / 刷新 / 登出 / 强制两步验证注册")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final RegistrationService registrationService;

    @Operation(summary = "注册",
            description = "用户名 + 密码 + 邮箱 + 6 位邮箱验证码（先调 /api/auth/register/email-code 获取）；"
                    + "手机号注册已暂时关闭；成功返回 201，不自动登录")
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<RegisterResponse>> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(authService.register(request)));
    }

    @Operation(summary = "发送注册邮箱验证码",
            description = "公开；发送 6 位数字验证码，10 分钟有效；邮箱已注册 409/20002，"
                    + "60 秒冷却与 5 次/小时（同邮箱）、20 次/小时（同 IP）超限 429/30002")
    @PostMapping("/register/email-code")
    public ApiResponse<RegisterEmailCodeResponse> sendRegisterEmailCode(
            @Valid @RequestBody RegisterEmailCodeRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(registrationService.requestEmailCode(
                request.email(), IpUtils.getClientIp(httpRequest)));
    }

    @Operation(summary = "登录", description = "account 可为用户名 / 邮箱 / 手机号，成功返回双 token 与用户摘要")
    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        return ApiResponse.ok(authService.login(request, IpUtils.getClientIp(httpRequest),
                httpRequest.getHeader(HttpHeaders.USER_AGENT), deviceId(httpRequest)));
    }

    @Operation(summary = "刷新令牌", description = "旧 refreshToken 立即失效（轮换），返回与登录相同结构")
    @PostMapping("/refresh")
    public ApiResponse<LoginResponse> refresh(@Valid @RequestBody RefreshRequest request, HttpServletRequest httpRequest) {
        return ApiResponse.ok(authService.refresh(request, IpUtils.getClientIp(httpRequest),
                httpRequest.getHeader(HttpHeaders.USER_AGENT), deviceId(httpRequest)));
    }

    @Operation(summary = "两步验证登录",
            description = "公开；用 5 分钟挑战令牌 + 6 位 TOTP / 恢复码换取双 token；错误 401/10007")
    @PostMapping("/2fa/verify")
    public ApiResponse<LoginResponse> verifyTwoFactor(
            @Valid @RequestBody TwoFactorVerifyRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(authService.verifyTwoFactor(
                request,
                IpUtils.getClientIp(httpRequest),
                httpRequest.getHeader(HttpHeaders.USER_AGENT),
                deviceId(httpRequest)));
    }

    @Operation(summary = "强制两步验证注册种子",
            description = "公开；用登录返回的 5 分钟挑战令牌换取 Base32 种子与 otpauth URI；"
                    + "非待注册态（未强制或已启用）409/20005")
    @PostMapping("/2fa/enroll/setup")
    public ApiResponse<TwoFactorSetupResponse> enrollTwoFactorSetup(
            @Valid @RequestBody TwoFactorEnrollSetupRequest request) {
        return ApiResponse.ok(authService.enrollTwoFactorSetup(request.challengeToken()));
    }

    @Operation(summary = "强制两步验证注册确认",
            description = "公开；挑战令牌 + 6 位码，成功即登录完成（双 token）并返回 10 个恢复码（仅此一次）；"
                    + "码错 401/10007")
    @PostMapping("/2fa/enroll/enable")
    public ApiResponse<TwoFactorEnrollEnableResponse> enrollTwoFactorEnable(
            @Valid @RequestBody TwoFactorEnrollEnableRequest request,
            HttpServletRequest httpRequest) {
        return ApiResponse.ok(authService.enrollTwoFactorEnable(
                request,
                IpUtils.getClientIp(httpRequest),
                httpRequest.getHeader(HttpHeaders.USER_AGENT),
                deviceId(httpRequest)));
    }

    @Operation(summary = "登出", description = "吊销当前 refreshToken 并立即使当前 access token 失效，返回 204；令牌无效返回 401")
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody LogoutRequest request,
                                       @AuthenticationPrincipal AuthPrincipal currentUser,
                                       HttpServletRequest httpRequest) {
        authService.logout(request, currentUser.userId(), bearerToken(httpRequest));
        return ResponseEntity.noContent().build();
    }

    /** 当前请求的 access token（已由 JwtAuthenticationFilter 校验过）；无头返回 null */
    private static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        String token = header.substring("Bearer ".length()).trim();
        return token.isEmpty() ? null : token;
    }

    /** X-Device-Id：可选、trim、最长 64；不是认证凭证，只用于「当前设备」标记 */
    private static String deviceId(HttpServletRequest request) {
        String value = request.getHeader("X-Device-Id");
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }
}

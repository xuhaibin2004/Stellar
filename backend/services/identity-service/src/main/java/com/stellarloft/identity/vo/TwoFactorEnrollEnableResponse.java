package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 199 注册确认成功响应：与 {@link LoginResponse} 成功形状逐字段一致，额外带一次性恢复码明文。
 * 不扩 LoginResponse（2/3 号接口契约只增 twoFactorEnrollRequired 一字段，硬约束）。
 */
@Schema(description = "强制两步验证注册确认响应")
public record TwoFactorEnrollEnableResponse(

        @Schema(description = "访问令牌（JWT，30 分钟）")
        String accessToken,

        @Schema(description = "刷新令牌（opaque 随机串，14 天，轮换制）")
        String refreshToken,

        @Schema(description = "令牌类型", example = "Bearer")
        String tokenType,

        @Schema(description = "accessToken 有效期（秒）", example = "1800")
        int expiresIn,

        @Schema(description = "用户摘要")
        LoginUserResponse user,

        @Schema(description = "是否等待两步验证（注册完成恒 false）")
        boolean twoFactorRequired,

        @Schema(description = "是否需要两步验证注册（注册完成恒 false）")
        boolean twoFactorEnrollRequired,

        @Schema(description = "挑战令牌（成功后为 null）", nullable = true)
        String challengeToken,

        @Schema(description = "挑战令牌有效期（秒），成功后为 0")
        int challengeExpiresIn,

        @Schema(description = "本次登录是否使用了恢复码（注册流程恒 false）")
        boolean usedRecoveryCode,

        @Schema(description = "剩余未使用恢复码数量（注册成功为 10）")
        Integer recoveryCodesRemaining,

        @Schema(description = "10 个恢复码明文，仅此一次返回")
        List<String> recoveryCodes) {
}
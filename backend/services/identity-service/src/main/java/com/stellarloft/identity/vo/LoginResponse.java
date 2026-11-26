package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 登录/刷新成功响应：双 token + 用户摘要。
 * 两步验证轮次追加 5 个字段；管理员账号安全轮次追加 twoFactorEnrollRequired（第 11 字段，只增不改）。
 */
@Schema(description = "登录/刷新响应")
public record LoginResponse(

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

        @Schema(description = "是否等待两步验证（true 时 token 与 user 均为 null）")
        boolean twoFactorRequired,

        @Schema(description = "两步验证挑战令牌（5 分钟），twoFactorRequired=true 时返回", nullable = true)
        String challengeToken,

        @Schema(description = "挑战令牌有效期（秒）", example = "300")
        int challengeExpiresIn,

        @Schema(description = "本次登录是否使用了恢复码")
        boolean usedRecoveryCode,

        @Schema(description = "剩余未使用恢复码数量；未使用恢复码登录为 null", nullable = true)
        Integer recoveryCodesRemaining,

        @Schema(description = "true = 密码已通过但必须先完成两步验证注册；与 twoFactorRequired 同时为 true（管理员账号安全轮次新增）")
        boolean twoFactorEnrollRequired) {

    /** 密码已通过、等待第二步：不签发任何 token */
    public static LoginResponse challenge(String challengeToken, int challengeExpiresIn) {
        return new LoginResponse(null, null, null, 0, null,
                true, challengeToken, challengeExpiresIn, false, null, false);
    }

    /** 强制两步验证的注册挑战：密码已通过但必须先完成注册，两布尔同时为 true，仍不签发任何 token */
    public static LoginResponse enrollChallenge(String challengeToken, int challengeExpiresIn) {
        return new LoginResponse(null, null, null, 0, null,
                true, challengeToken, challengeExpiresIn, false, null, true);
    }
}
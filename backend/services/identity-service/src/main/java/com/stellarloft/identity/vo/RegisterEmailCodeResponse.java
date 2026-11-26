package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 注册邮箱验证码响应：只回传「已发出」与两个时间口径，<b>不回传验证码本身</b>。
 *
 * <p>{@code expiresInSeconds} 用于前端展示有效期；{@code resendAfterSeconds} 用于倒计时按钮，
 * 与后端 60 秒冷却同源，避免前端自己写死一个和配置不一致的数字。
 */
@Schema(description = "注册邮箱验证码响应")
public record RegisterEmailCodeResponse(

        @Schema(description = "验证码邮件是否已入队", example = "true")
        boolean sent,

        @Schema(description = "验证码有效期（秒）", example = "600")
        long expiresInSeconds,

        @Schema(description = "多少秒后可再次发送", example = "60")
        long resendAfterSeconds
) {
}

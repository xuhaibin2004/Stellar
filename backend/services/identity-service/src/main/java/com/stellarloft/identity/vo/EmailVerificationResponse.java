package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/** 141/142 发送验证 / 换绑确认邮件的响应。 */
@Schema(description = "邮件发送响应")
public record EmailVerificationResponse(
        @Schema(description = "是否已入队")
        boolean queued,
        @Schema(description = "令牌过期时间")
        LocalDateTime expiresAt) {
}
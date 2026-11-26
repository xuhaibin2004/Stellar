package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/** 146 重置令牌信息（GET 只读，不消费令牌）；失效也返回 200 + valid=false。 */
@Schema(description = "重置密码令牌信息")
public record ResetInfoResponse(
        @Schema(description = "链接是否有效")
        boolean valid,
        @Schema(description = "失效原因：NOT_FOUND / USED / EXPIRED / INVALID；有效为 null", nullable = true)
        String reason,
        @Schema(description = "账号邮箱（脱敏）；无效为 null", nullable = true)
        String email,
        @Schema(description = "令牌过期时间；无效为 null", nullable = true)
        LocalDateTime expiresAt) {
}
package com.stellarloft.mail.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "邮箱投递抑制状态")
public record EmailSuppressionResponse(
        @Schema(description = "是否被抑制") boolean suppressed,
        @Schema(description = "抑制原因：BOUNCE_PERMANENT", nullable = true) String reason,
        @Schema(description = "写入时间", nullable = true) LocalDateTime createdAt) {
}
package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 举报提交结果（201）。
 */
@Schema(description = "举报提交结果")
public record ReportCreatedResponse(

        @Schema(description = "举报工单 ID（字符串形式）")
        Long id,

        @Schema(description = "状态，提交后恒为 PENDING")
        String status,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {
}
package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 申诉提交成功响应。
 *
 * <p>只回 id / status / createdAt：提交时不做任何远端联动，也没有需要回显的审理信息。
 */
@Schema(description = "申诉提交成功响应")
public record AppealCreatedResponse(

        @Schema(description = "申诉工单 ID（字符串形式）")
        Long id,

        @Schema(description = "初始状态，固定 PENDING")
        String status,

        @Schema(description = "提交时间（数据库维护）")
        LocalDateTime createdAt
) {
}

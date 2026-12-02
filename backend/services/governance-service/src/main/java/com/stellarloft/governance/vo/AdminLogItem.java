package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 后台操作日志项（仅 ADMIN 可查）。
 */
@Schema(description = "治理操作日志项")
public record AdminLogItem(

        @Schema(description = "日志 ID（字符串形式）")
        Long id,

        @Schema(description = "操作人摘要")
        AdminReportItem.UserSummary operator,

        @Schema(description = "动作，如 POST_HIDE / USER_BAN")
        String action,

        @Schema(description = "目标类型")
        String targetType,

        @Schema(description = "目标 ID")
        Long targetId,

        @Schema(description = "原因 / 备注 / 结果摘要", nullable = true)
        String detail,

        @Schema(description = "操作时间")
        LocalDateTime createdAt,

        @Schema(description = "执行状态：SUCCESS / FAILED / UNKNOWN（对账任务标记）", nullable = true)
        String status,

        @Schema(description = "失败 / 未知原因（仅 FAILED / UNKNOWN 非空，脱敏截断 255）", nullable = true)
        String error
) {

    /**
     * 兼容既有 7 参调用方（含导出 CSV 的旧消费语义）：默认 {@code status=SUCCESS}、{@code error=null}。
     */
    public AdminLogItem(Long id, AdminReportItem.UserSummary operator, String action, String targetType,
            Long targetId, String detail, LocalDateTime createdAt) {
        this(id, operator, action, targetType, targetId, detail, createdAt, "SUCCESS", null);
    }
}
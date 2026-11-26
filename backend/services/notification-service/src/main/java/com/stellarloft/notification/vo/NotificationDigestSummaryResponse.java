package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "通知摘要（列表项）")
public record NotificationDigestSummaryResponse(
        @Schema(description = "摘要 ID（字符串形式）") Long id,
        @Schema(description = "频率：DAILY / WEEKLY") String frequency,
        @Schema(description = "统计窗口开始（含）") LocalDateTime periodStart,
        @Schema(description = "统计窗口结束（不含；整点）") LocalDateTime periodEnd,
        @Schema(description = "窗口内未读通知数") int notificationCount,
        @Schema(description = "窗口内不同触发者数") int actorCount,
        @Schema(description = "摘要分组数") int groupCount,
        @Schema(description = "生成时间") LocalDateTime createdAt) {
}
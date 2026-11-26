package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "通知摘要设置（无行时 enabled=false / DAILY / 9 / 1）")
public record NotificationDigestSettingResponse(
        @Schema(description = "是否开启摘要") boolean enabled,
        @Schema(description = "频率：DAILY / WEEKLY") String frequency,
        @Schema(description = "生成小时 0-23（Asia/Shanghai）") int deliveryHour,
        @Schema(description = "每周生成日 1 周一 … 7 周日（仅 WEEKLY）") int deliveryDayOfWeek,
        @Schema(description = "最近一次调度生成时间；从未生成为 null", nullable = true)
        LocalDateTime lastGeneratedAt) {
}
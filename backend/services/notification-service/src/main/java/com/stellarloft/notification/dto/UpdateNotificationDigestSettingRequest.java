package com.stellarloft.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** 全量覆盖（不是 PATCH）：四个字段全部必填。 */
@Schema(description = "更新通知摘要设置（全量覆盖）")
public record UpdateNotificationDigestSettingRequest(
        @NotNull(message = "enabled 不能为空")
        @Schema(description = "是否开启摘要")
        Boolean enabled,

        @NotBlank(message = "frequency 不能为空")
        @Pattern(regexp = "DAILY|WEEKLY", message = "frequency 只能是 DAILY 或 WEEKLY")
        @Schema(description = "频率：DAILY / WEEKLY", example = "DAILY")
        String frequency,

        @NotNull(message = "deliveryHour 不能为空")
        @Min(value = 0, message = "deliveryHour 最小为 0")
        @Max(value = 23, message = "deliveryHour 最大为 23")
        @Schema(description = "生成小时 0-23", example = "9")
        Integer deliveryHour,

        @NotNull(message = "deliveryDayOfWeek 不能为空")
        @Min(value = 1, message = "deliveryDayOfWeek 最小为 1")
        @Max(value = 7, message = "deliveryDayOfWeek 最大为 7")
        @Schema(description = "每周生成日 1 周一 … 7 周日（仅 WEEKLY）", example = "1")
        Integer deliveryDayOfWeek) {
}
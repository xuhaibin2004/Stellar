package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 管理员人工调分请求（仅 ADMIN）。
 *
 * <p>delta 允许正负（奖惩双向），单次幅度限制在 ±10000 防误操作；
 * 声望 0 下限截断由 identity 侧负责，DTO 只保证类型与原因长度。
 */
@Schema(description = "管理员人工调分请求")
public record AdminReputationAdjustRequest(

        @Schema(description = "调分值，正数为奖励、负数为扣减，-10000 ~ 10000")
        @NotNull(message = "调分值不能为空")
        @Min(value = -10000, message = "单次调分不能低于 -10000")
        @Max(value = 10000, message = "单次调分不能超过 10000")
        Integer delta,

        @Schema(description = "调分原因，1-255 字符")
        @NotBlank(message = "调分原因不能为空")
        @Size(max = 255, message = "调分原因不能超过 255 字")
        String reason) {
}

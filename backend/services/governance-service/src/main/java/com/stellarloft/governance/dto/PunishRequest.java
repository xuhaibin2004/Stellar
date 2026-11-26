package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 处罚请求（封禁 / 禁言共用）。
 *
 * <p>封禁：days 为 null 表示永久，1-3650 表示限期；禁言：days 必填 1-365。
 * 具体范围由 Service 按动作校验，DTO 只保证类型与原因长度。
 */
@Schema(description = "处罚请求")
public record PunishRequest(

        @Schema(description = "天数；封禁留空表示永久，禁言必填 1-365", nullable = true)
        Integer days,

        @Schema(description = "处罚原因，1-255 字符")
        @NotBlank(message = "处罚原因不能为空")
        @Size(max = 255, message = "处罚原因最多 255 个字符")
        String reason
) {
}
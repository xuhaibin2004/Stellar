package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 后台手动授予徽章请求（仅 ADMIN）。重复授予幂等（{@code granted=false}，
 * 不重复发 {@code BadgeAwardedEvent}）；停用徽章禁止新授予（409/20005）。
 */
@Schema(description = "后台手动授予徽章请求")
public record AdminBadgeGrantRequest(

        @NotBlank(message = "徽章编码不能为空")
        @Size(max = 32, message = "徽章编码不能超过 32 字")
        @Schema(description = "程序判定用唯一编码")
        String badgeCode,

        @Size(max = 255, message = "授予原因不能超过 255 字")
        @Schema(description = "授予原因（写入治理审计，可选）", nullable = true)
        String reason) {
}

package com.stellarloft.mail.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 确认退订（接口 139）。
 *
 * <p>scope 可省略（默认 CATEGORY）；显式传值只接受 CATEGORY / ALL，其他值 400/10001。
 * 注意 {@code @Pattern} 对 null 视为通过 —— 这正是「可省略」的实现方式。
 */
@Schema(description = "确认退订请求")
public record EmailUnsubscribeRequest(
        @NotBlank(message = "token 不能为空")
        @Schema(description = "邮件里的退订 token")
        String token,

        @Pattern(regexp = "CATEGORY|ALL", message = "scope 只能是 CATEGORY 或 ALL")
        @Schema(description = "退订范围：CATEGORY（默认）/ ALL", nullable = true)
        String scope) {
}
package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 152 / 153 的敏感操作请求：当前密码 + TOTP 或恢复码。
 * code 允许 6 位数字或 XXXX-XXXX-XXXX-XXXX，精确格式由 Service 判断。
 */
@Schema(description = "关闭两步验证 / 重生成恢复码请求")
public record TwoFactorDisableRequest(
        @NotBlank(message = "当前密码不能为空")
        @Size(max = 32, message = "密码长度不能超过 32 位")
        String password,
        @NotBlank(message = "验证码不能为空")
        @Size(max = 19, message = "恢复码长度不正确")
        String code) {
}
package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 149 两步验证登录请求。code 可以是 6 位 TOTP 或 XXXX-XXXX-XXXX-XXXX 恢复码，
 * 精确格式由 Service 判断，不要用 @Pattern("\\d{6}") 把恢复码挡在门外。
 */
@Schema(description = "两步验证登录请求")
public record TwoFactorVerifyRequest(
        @NotBlank(message = "挑战令牌不能为空")
        String challengeToken,
        @NotBlank(message = "验证码不能为空")
        @Size(max = 19, message = "验证码长度不正确")
        String code) {
}
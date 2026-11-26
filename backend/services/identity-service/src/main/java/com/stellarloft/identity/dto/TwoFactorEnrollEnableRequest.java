package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 199 强制两步验证注册确认请求。code 为当前待启用种子的 6 位 TOTP，
 * 精确格式由 Service 判断（码错 10007），不用 @Pattern 把边界挡在门外。
 */
@Schema(description = "强制两步验证注册确认请求")
public record TwoFactorEnrollEnableRequest(
        @NotBlank(message = "挑战令牌不能为空")
        String challengeToken,
        @NotBlank(message = "验证码不能为空")
        @Size(max = 19, message = "验证码长度不正确")
        String code) {
}
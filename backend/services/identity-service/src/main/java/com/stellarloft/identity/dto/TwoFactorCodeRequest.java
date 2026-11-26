package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** 151 确认启用两步验证：6 位 TOTP 码。 */
@Schema(description = "确认启用两步验证请求")
public record TwoFactorCodeRequest(
        @NotBlank(message = "验证码不能为空")
        @Pattern(regexp = "\\d{6}", message = "验证码必须是 6 位数字")
        String code) {
}
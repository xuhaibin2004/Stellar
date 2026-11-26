package com.stellarloft.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 接口 185：请求注销。TOTP 仅在两步验证启用时强制校验。 */
public record AccountDeletionRequestRequest(
        @NotBlank(message = "密码不能为空")
        @Size(max = 32, message = "密码长度不能超过 32 位")
        String password,

        @Size(max = 32, message = "验证码长度不能超过 32 位")
        String totpCode) {
}
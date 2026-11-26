package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 142 发起邮箱换绑 / 绑定：必须提供当前密码。 */
@Schema(description = "邮箱换绑请求")
public record ChangeEmailRequest(
        @Schema(description = "新邮箱", example = "new@example.com")
        @NotBlank(message = "邮箱不能为空")
        @Email(message = "邮箱格式不正确")
        @Size(max = 128, message = "邮箱不能超过 128 个字符")
        String newEmail,

        @Schema(description = "当前登录密码")
        @NotBlank(message = "密码不能为空")
        @Size(max = 32, message = "密码不能超过 32 个字符")
        String password) {
}
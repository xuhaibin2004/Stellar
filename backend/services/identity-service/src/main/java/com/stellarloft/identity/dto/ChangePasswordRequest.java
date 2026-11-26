package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 148 修改密码：当前密码 + 新密码（规则与注册一致）。 */
@Schema(description = "修改密码请求")
public record ChangePasswordRequest(
        @Schema(description = "当前登录密码")
        @NotBlank(message = "密码不能为空")
        @Size(max = 32, message = "密码不能超过 32 个字符")
        String currentPassword,

        @Schema(description = "新密码，8-32 位且同时包含字母与数字")
        @NotBlank(message = "密码不能为空")
        @Size(min = 8, max = 32, message = "密码须为 8-32 位")
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "密码须同时包含字母与数字")
        String newPassword) {
}
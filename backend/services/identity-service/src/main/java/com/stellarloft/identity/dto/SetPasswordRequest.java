package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * OAuth 无密码用户设置初始密码请求（复杂度口径与注册 / 改密完全一致）。
 */
@Schema(description = "设置初始登录密码请求")
public record SetPasswordRequest(

        @Schema(description = "新密码，8-32 位且同时包含字母与数字")
        @NotBlank(message = "密码不能为空")
        @Size(min = 8, max = 32, message = "密码须为 8-32 位")
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "密码须同时包含字母与数字")
        String newPassword) {
}

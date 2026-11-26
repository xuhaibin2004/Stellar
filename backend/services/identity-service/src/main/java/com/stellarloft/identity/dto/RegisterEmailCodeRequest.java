package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 注册邮箱验证码请求（公开）：只收邮箱，服务端自行生成 6 位码并投递。
 *
 * <p>不接收用户名 / 密码：发码与建号解耦，用户可以先拿码再填其它字段，
 * 也避免把密码提前送进一条不建号的请求。
 */
@Schema(description = "注册邮箱验证码请求")
public record RegisterEmailCodeRequest(

        @Schema(description = "接收验证码的邮箱", example = "dev@example.com")
        @NotBlank(message = "邮箱不能为空")
        @Email(message = "邮箱格式不正确")
        @Size(max = 128, message = "邮箱不能超过 128 个字符")
        String email
) {
}

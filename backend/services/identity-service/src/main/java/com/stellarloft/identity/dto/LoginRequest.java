package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 登录请求：account 自动识别类型（含 @ → 邮箱；11 位纯数字 → 手机号；否则用户名）。
 *
 * <p>长度上限是安全措施而非体验优化：超长输入会放大 JSON 反序列化与内存开销，
 * 也会让限流键（含 account）变得又长又碎。上限取「邮箱 254 + 余量」与
 * 「BCrypt 72 字节有效输入的宽裕值」，超出直接 400/10001，不会进 BCrypt。
 */
@Schema(description = "登录请求")
public record LoginRequest(

        @Schema(description = "账号：用户名 / 邮箱 / 手机号", example = "stellar_dev")
        @NotBlank(message = "账号不能为空")
        @Size(max = 320, message = "账号长度不合法")
        String account,

        @Schema(description = "密码")
        @NotBlank(message = "密码不能为空")
        @Size(max = 128, message = "密码长度不合法")
        String password
) {
}
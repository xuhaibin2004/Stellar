package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 注册响应：只回传 ID 与用户名，注册成功不自动登录。
 */
@Schema(description = "注册响应")
public record RegisterResponse(

        @Schema(description = "用户 ID（字符串形式）", example = "194857293847123456")
        Long id,

        @Schema(description = "用户名（统一小写）", example = "stellar_dev")
        String username
) {
}
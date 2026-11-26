package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 145 找回密码响应：恒 accepted=true（防枚举）。 */
@Schema(description = "找回密码响应")
public record ForgotPasswordResponse(
        @Schema(description = "是否已受理（恒 true，不暴露邮箱是否存在）")
        boolean accepted) {
}
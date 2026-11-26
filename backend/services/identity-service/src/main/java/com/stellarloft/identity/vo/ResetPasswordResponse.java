package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 147 重置密码结果。 */
@Schema(description = "重置密码结果")
public record ResetPasswordResponse(
        @Schema(description = "是否重置成功")
        boolean reset,
        @Schema(description = "账号邮箱（脱敏）")
        String email) {
}
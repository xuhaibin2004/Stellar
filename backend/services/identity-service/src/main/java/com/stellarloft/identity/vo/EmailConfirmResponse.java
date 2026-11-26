package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 144 确认结果：changed=true 表示换绑（false 表示验证）。 */
@Schema(description = "邮箱确认结果")
public record EmailConfirmResponse(
        @Schema(description = "用途：VERIFY_EMAIL / CHANGE_EMAIL")
        String purpose,
        @Schema(description = "生效邮箱（脱敏）")
        String email,
        @Schema(description = "是否换绑（false = 仅验证）")
        boolean changed) {
}
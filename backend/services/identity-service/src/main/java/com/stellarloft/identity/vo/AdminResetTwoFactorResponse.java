package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 201 重置两步验证结果：重置不动强制标记，回显给前端提示。 */
@Schema(description = "管理员重置两步验证结果")
public record AdminResetTwoFactorResponse(

        @Schema(description = "是否已重置（恒 true）")
        boolean reset,

        @Schema(description = "目标用户当前是否仍被强制两步验证（重置不改强制标记）")
        boolean totpRequired) {
}
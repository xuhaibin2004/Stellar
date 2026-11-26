package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 202 强制开关结果：幂等重复设置 changed=false（审计仍写）。 */
@Schema(description = "强制两步验证开关结果")
public record AdminRequiredToggleResponse(

        @Schema(description = "目标用户当前是否被强制两步验证")
        boolean totpRequired,

        @Schema(description = "本次是否发生状态变化（幂等重复为 false）")
        boolean changed) {
}
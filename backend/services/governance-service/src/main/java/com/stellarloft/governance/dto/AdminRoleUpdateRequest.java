package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 角色升降请求（仅 ADMIN）。
 *
 * <p>角色的合法取值与升降规则（版主只能降为 USER、不可给他人提权等）
 * 由 user 模块的状态机校验，DTO 只保证非空与原因长度。
 */
@Schema(description = "角色升降请求")
public record AdminRoleUpdateRequest(

        @Schema(description = "目标角色，如 USER / MODERATOR / ADMIN")
        @NotBlank(message = "角色不能为空")
        String role,

        @Schema(description = "调整原因，1-255 字符")
        @NotBlank(message = "调整原因不能为空")
        @Size(max = 255, message = "调整原因不能超过 255 字")
        String reason) {
}

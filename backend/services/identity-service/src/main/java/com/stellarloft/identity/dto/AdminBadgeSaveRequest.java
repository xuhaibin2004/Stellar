package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * 后台新建徽章请求（仅 ADMIN）。{@code is_system} 恒为 0（系统内置徽章只能由迁移种子产生）；
 * {@code code} 一经创建永久占坑（逻辑删下 uk_code 仍全局唯一），冲突返回 409/20007。
 */
@Schema(description = "后台新建徽章请求")
public record AdminBadgeSaveRequest(

        @NotBlank(message = "徽章编码不能为空")
        @Pattern(regexp = "^[A-Z][A-Z0-9_]{1,31}$", message = "徽章编码须以大写字母开头，仅含大写字母 / 数字 / 下划线，长度 2-32")
        @Schema(description = "程序判定用唯一编码")
        String code,

        @NotBlank(message = "徽章名称不能为空")
        @Size(max = 32, message = "徽章名称不能超过 32 字")
        @Schema(description = "展示名")
        String name,

        @NotBlank(message = "徽章说明不能为空")
        @Size(max = 200, message = "徽章说明不能超过 200 字")
        @Schema(description = "获得条件说明")
        String description,

        @NotBlank(message = "徽章图标不能为空")
        @Size(max = 16, message = "徽章图标不能超过 16 字符")
        @Schema(description = "图标字符（emoji）")
        String icon,

        @PositiveOrZero(message = "展示序号不能为负")
        @Schema(description = "升序展示序号；缺省 0", nullable = true)
        Integer sortOrder,

        @Schema(description = "是否启用；缺省 true", nullable = true)
        Boolean isActive) {
}

package com.stellarloft.identity.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * 后台修改徽章请求（仅 ADMIN）。<b>刻意不含 code 字段</b>：徽章编码是程序判定键
 * （collectCandidates / content 模块硬编码依赖），创建后只读；
 * {@code isSystem=1} 的系统内置徽章不允许 {@code isActive=false}（防自动发奖规则失效）。
 */
@Schema(description = "后台修改徽章请求")
public record AdminBadgeUpdateRequest(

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
        @Schema(description = "升序展示序号；缺省保持不变", nullable = true)
        Integer sortOrder,

        @Schema(description = "是否启用；缺省保持不变", nullable = true)
        Boolean isActive) {
}

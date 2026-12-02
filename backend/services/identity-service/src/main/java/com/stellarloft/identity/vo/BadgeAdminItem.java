package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 后台徽章定义项（仅 ADMIN，{@code /api/admin/badges}）。
 * {@code holderCount} 由一次 GROUP BY 组装（禁止 N+1）；
 * {@code isSystem=1} 的系统内置徽章不可删、不可改 code、不可停用。
 */
@Schema(description = "后台徽章定义项")
public record BadgeAdminItem(

        @Schema(description = "徽章 ID")
        Long id,

        @Schema(description = "程序判定用唯一编码（创建后只读）")
        String code,

        @Schema(description = "展示名")
        String name,

        @Schema(description = "获得条件说明")
        String description,

        @Schema(description = "图标字符（emoji）")
        String icon,

        @Schema(description = "升序展示序号")
        Integer sortOrder,

        @Schema(description = "是否系统内置（不可删 / 不可改 code / 不可停用）")
        boolean isSystem,

        @Schema(description = "是否启用（停用后不可新授予）")
        boolean isActive,

        @Schema(description = "持有人数")
        int holderCount,

        @Schema(description = "创建时间", nullable = true)
        LocalDateTime createdAt,

        @Schema(description = "更新时间", nullable = true)
        LocalDateTime updatedAt) {
}

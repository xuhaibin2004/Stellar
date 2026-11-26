package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 徽章墙项：全部定义 + 是否获得 + 获得时间。
 * 布尔与时间在内存合并（一次查定义 + 一次查该用户的徽章），禁止 N+1。
 */
@Schema(description = "徽章墙项")
public record BadgeView(

        @Schema(description = "程序判定用编码")
        String code,

        @Schema(description = "展示名")
        String name,

        @Schema(description = "获得条件说明")
        String description,

        @Schema(description = "图标字符（emoji）")
        String icon,

        @Schema(description = "当前用户是否已获得")
        boolean earned,

        @Schema(description = "获得时间；未获得为 null", nullable = true)
        LocalDateTime earnedAt
) {
}
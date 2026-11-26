package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 公开公告列表项 / 横幅项：不含正文大字段与 createdBy（内部信息不出公开 DTO）。
 */
@Schema(description = "公开公告项")
public record AnnouncementListItem(

        @Schema(description = "公告 ID（字符串形式）")
        Long id,

        @Schema(description = "标题")
        String title,

        @Schema(description = "摘要")
        String summary,

        @Schema(description = "级别：NORMAL / IMPORTANT")
        String level,

        @Schema(description = "是否置顶")
        Boolean isPinned,

        @Schema(description = "发布时间")
        LocalDateTime publishedAt,

        @Schema(description = "创建时间")
        LocalDateTime createdAt
) {
}
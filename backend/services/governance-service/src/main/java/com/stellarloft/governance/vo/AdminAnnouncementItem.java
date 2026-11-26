package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 后台公告项：公开字段 + 内部状态与创建人摘要（仅 ADMIN 可见）。
 */
@Schema(description = "后台公告项")
public record AdminAnnouncementItem(

        @Schema(description = "公告 ID（字符串形式）")
        Long id,

        @Schema(description = "标题")
        String title,

        @Schema(description = "摘要")
        String summary,

        @Schema(description = "级别：NORMAL / IMPORTANT")
        String level,

        @Schema(description = "状态：DRAFT / PUBLISHED / ARCHIVED")
        String status,

        @Schema(description = "是否置顶")
        Boolean isPinned,

        @Schema(description = "发布时间", nullable = true)
        LocalDateTime publishedAt,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "更新时间")
        LocalDateTime updatedAt,

        @Schema(description = "Markdown 正文（编辑表单回填用；公开列表 DTO 不含此字段）")
        String contentMarkdown,

        @Schema(description = "创建人摘要")
        Author createdBy
) {

    @Schema(description = "创建人摘要")
    public record Author(
            Long id,
            String nickname
    ) {
    }
}
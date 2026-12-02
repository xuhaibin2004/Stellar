package com.stellarloft.governance.service;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 公开公告详情：列表项全部字段 + Markdown 正文（渲染在前端 MarkdownView，html:false + DOMPurify）。
 */
@Schema(description = "公开公告详情")
public record AnnouncementDetail(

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
        java.time.LocalDateTime publishedAt,

        @Schema(description = "创建时间")
        java.time.LocalDateTime createdAt,

        @Schema(description = "Markdown 原文")
        String contentMarkdown,

        @Schema(description = "当前用户是否已读；游客固定 null", nullable = true)
        Boolean isRead,

        @Schema(description = "当前用户是否已确认强制弹窗；游客固定 null", nullable = true)
        Boolean acknowledged
) {
}
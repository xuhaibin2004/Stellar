package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 待确认强制弹窗项：登录用户未确认的 forcePopup 公告（弹窗正文渲染素材，
 * Markdown 原文由前端渲染消毒）。
 */
@Schema(description = "待确认强制弹窗项")
public record AnnouncementPopupItem(

        @Schema(description = "公告 ID（字符串形式）")
        Long id,

        @Schema(description = "标题")
        String title,

        @Schema(description = "摘要")
        String summary,

        @Schema(description = "Markdown 原文")
        String contentMarkdown,

        @Schema(description = "级别：NORMAL / IMPORTANT")
        String level,

        @Schema(description = "是否置顶横幅")
        Boolean pinned,

        @Schema(description = "发布时间")
        LocalDateTime publishedAt
) {
}

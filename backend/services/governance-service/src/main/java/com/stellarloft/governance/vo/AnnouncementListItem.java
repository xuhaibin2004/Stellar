package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 公开公告列表项 / 横幅项：不含正文大字段与 createdBy（内部信息不出公开 DTO）。
 * isRead / acknowledged 是<b>当前登录用户</b>的已读态：游客固定 null；共享缓存只存游客骨架，
 * 登录用户的状态在内存按 t_announcement_read 拼装（绝不写回缓存）。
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
        LocalDateTime createdAt,

        @Schema(description = "当前用户是否已读；游客固定 null", nullable = true)
        Boolean isRead,

        @Schema(description = "当前用户是否已确认强制弹窗；游客固定 null", nullable = true)
        Boolean acknowledged
) {
}
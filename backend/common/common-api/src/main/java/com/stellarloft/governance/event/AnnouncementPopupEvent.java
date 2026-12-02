package com.stellarloft.governance.event;

import java.time.LocalDateTime;

/**
 * 重要公告强制弹窗事件（公告进入 PUBLISHED 状态时产生）。
 *
 * <p>不向 {@code t_notification} 写扩散：通知服务经 Redis Pub/Sub 全站 SSE 广播
 * {@code announcement_popup} 帧唤醒在线用户；离线 / 断线用户由
 * {@code GET /api/announcements/pending-popups} 查权威库兜底。载荷是快照，
 * 监听器不反查业务表。
 *
 * @param announcementId 公告 ID
 * @param title          标题
 * @param summary        列表摘要
 * @param contentMarkdown Markdown 原文（弹窗正文渲染素材）
 * @param level          NORMAL / IMPORTANT
 * @param pinned         是否置顶横幅
 * @param publishedAt    发布时间
 * @param popupExpiresAt 弹窗有效截止时间；null 表示发布期内持续生效
 */
public record AnnouncementPopupEvent(
        Long announcementId,
        String title,
        String summary,
        String contentMarkdown,
        String level,
        boolean pinned,
        LocalDateTime publishedAt,
        LocalDateTime popupExpiresAt
) {
}

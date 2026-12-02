package com.stellarloft.governance.listener;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.governance.event.AccountPunishedEvent;
import com.stellarloft.governance.event.AnnouncementPopupEvent;
import com.stellarloft.governance.event.ContentModeratedEvent;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.notification.api.NotificationEventTypes;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * governance 侧通知事件的 Outbox 记录器。
 */
@Component
@RequiredArgsConstructor
public class NotificationEventForwarder {

    private final OutboxWriter outboxWriter;

    @EventListener
    public void onContentReviewed(ContentReviewedEvent event) {
        outboxWriter.append("governance", "NOTIFICATION_EVENT", NotificationEventTypes.CONTENT_REVIEWED,
                "notif:user:" + event.authorId(), event);
    }

    @EventListener
    public void onContentModerated(ContentModeratedEvent event) {
        outboxWriter.append("governance", "NOTIFICATION_EVENT", NotificationEventTypes.CONTENT_MODERATED,
                "notif:user:" + event.recipientId(), event);
    }

    @EventListener
    public void onReportResolved(ReportResolvedEvent event) {
        outboxWriter.append("governance", "NOTIFICATION_EVENT", NotificationEventTypes.REPORT_RESOLVED,
                "notif:user:" + event.reporterId(), event);
    }

    @EventListener
    public void onAccountPunished(AccountPunishedEvent event) {
        outboxWriter.append("governance", "NOTIFICATION_EVENT", NotificationEventTypes.ACCOUNT_PUNISHED,
                "notif:user:" + event.recipientId(), event);
    }

    @EventListener
    public void onAnnouncementPopup(AnnouncementPopupEvent event) {
        // 强制弹窗不写 t_notification 扩散：聚合键用公告 ID，通知服务经 Redis Pub/Sub 全站 SSE 广播
        outboxWriter.append("governance", "NOTIFICATION_EVENT", NotificationEventTypes.ANNOUNCEMENT_POPUP,
                "announcement:" + event.announcementId(), event);
    }
}

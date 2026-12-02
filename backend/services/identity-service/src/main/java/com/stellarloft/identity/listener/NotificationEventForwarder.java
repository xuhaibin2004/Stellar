package com.stellarloft.identity.listener;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.identity.event.UserFollowedEvent;
import com.stellarloft.identity.event.UserSessionsRevokedEvent;
import com.stellarloft.notification.api.NotificationEventTypes;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * identity 侧通知 / SSE 断开事件的 Outbox 记录器。
 */
@Component
@RequiredArgsConstructor
public class NotificationEventForwarder {

    private final OutboxWriter outboxWriter;

    @EventListener
    public void onUserFollowed(UserFollowedEvent event) {
        outboxWriter.append("identity", "NOTIFICATION_EVENT", NotificationEventTypes.USER_FOLLOWED,
                "notif:user:" + event.followeeId(), event);
    }

    @EventListener
    public void onBadgeAwarded(BadgeAwardedEvent event) {
        outboxWriter.append("identity", "NOTIFICATION_EVENT", NotificationEventTypes.BADGE_AWARDED,
                "notif:user:" + event.userId(), event);
    }

    @EventListener
    public void onUserSessionsRevoked(UserSessionsRevokedEvent event) {
        outboxWriter.append("identity", "SSE_DISCONNECT", "SSE_DISCONNECT",
                "user:" + event.userId(), event);
    }

    @EventListener
    public void onUserBlocked(UserBlockedEvent event) {
        if (event != null && event.blockerId() != null) {
            outboxWriter.append("identity", "NOTIFICATION_EVENT", NotificationEventTypes.USER_BLOCKED,
                    "notif:user:" + event.blockerId(), event);
        }
    }

    /**
     * 到期自动解封 / 解禁 → 站内通知。
     *
     * <p>与其它监听器一样在当前事务内写 Outbox：状态恢复与通知同提交、同回滚。
     * 聚合键沿用 {@code notif:user:{id}}，与既有通知事件同口径（便于按用户追溯投递顺序）。
     */
    @EventListener
    public void onAccountPunishmentLifted(AccountPunishmentLiftedEvent event) {
        String type = event.unban()
                ? NotificationEventTypes.ACCOUNT_UNBANNED
                : NotificationEventTypes.ACCOUNT_UNMUTED;
        outboxWriter.append("identity", "NOTIFICATION_EVENT", type,
                "notif:user:" + event.recipientId(), event);
    }
}

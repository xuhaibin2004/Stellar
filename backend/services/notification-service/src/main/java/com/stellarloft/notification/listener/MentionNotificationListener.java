package com.stellarloft.notification.listener;

import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.mail.api.MailTriggerDto;
import com.stellarloft.notification.client.NotificationMailClient;
import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.notification.vo.NotificationResponse;
import com.stellarloft.notification.service.NotificationService;
import com.stellarloft.notification.service.NotificationStreamService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import com.stellarloft.notification.map.NotificationEmailMapper;

/**
 * @提醒通知监听器：事务提交后异步为每个被提醒人落一条 MENTION 通知并复用既有 SSE 帧推送。
 *
 * <p>复用 {@code event: notification} 帧（载荷 {notification, unreadCount}），不新增通道、
 * 不改帧格式；单个接收者失败只记 warn 并继续下一个。日志不含文案、标题与用户名列表。
 *
 * <p>邮件轮次：@提醒 不经过 {@code NotificationEventListener}（它只有 11 个事件），
 * 因此邮件入队必须在这里也接一次，否则 MENTION 永远收不到邮件。
 */
@Slf4j
@Component
public class MentionNotificationListener {

    private final NotificationService notificationService;
    private final NotificationStreamService notificationStreamService;
    private final NotificationMailClient notificationMailClient;

    public MentionNotificationListener(NotificationService notificationService,
                                       NotificationStreamService notificationStreamService,
                                       NotificationMailClient notificationMailClient) {
        this.notificationService = notificationService;
        this.notificationStreamService = notificationStreamService;
        this.notificationMailClient = notificationMailClient;
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMentioned(MentionEvent event) {
        for (Long recipientId : event.mentionedUserIds()) {
            try {
                NotificationResponse created = notificationService.onMentioned(event, recipientId);
                if (created != null) {
                    enqueueEmail(recipientId, created);
                    notificationStreamService.push(recipientId, created,
                            notificationService.countUnread(recipientId));
                }
            } catch (Exception e) {
                // 单个接收者失败不影响其他被提醒人；只记定位信息，不记文案
                log.warn("提醒通知失败: targetType={}, actorId={}, recipientId={}",
                        event.targetType(), event.actorId(), recipientId, e);
            }
        }
    }

    private void enqueueEmail(Long recipientId, NotificationResponse created) {
        if (notificationMailClient == null) {
            return;
        }
        try {
            notificationMailClient.enqueue(new MailTriggerDto(recipientId, MailCategoryRef.MENTION,
                    created.id(), created.content(), NotificationEmailMapper.linkPathOf(created)));
        } catch (Exception e) {
            log.warn("提醒邮件入队失败: notificationId={}, recipientId={}", created.id(), recipientId, e);
        }
    }
}

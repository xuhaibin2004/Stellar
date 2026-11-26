package com.stellarloft.notification.outbox;

import com.stellarloft.common.outbox.OutboxRetentionCleaner;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * notification 作为跨服务事件消费者的 Inbox 清理任务。
 *
 * <p>notification 不生产 Outbox 事件，只消费 content / identity / governance 的
 * {@code NOTIFICATION_EVENT}，因此只需清理自己的 inbox 行。分批与批数上限由
 * {@link OutboxRetentionCleaner} 负责。
 */
@Component
@RequiredArgsConstructor
public class NotificationOutboxCleanupJob {

    private final OutboxRetentionCleaner retentionCleaner;

    @Scheduled(cron = "${stellar.outbox.cleanup-cron:0 15 4 * * *}", zone = "Asia/Shanghai")
    public void cleanup() {
        retentionCleaner.cleanupInbox("notification", LocalDateTime.now());
    }
}

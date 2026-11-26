package com.stellarloft.content.outbox;

import com.stellarloft.common.outbox.OutboxRetentionCleaner;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * content 生产 Outbox 与相关 Inbox 的过期清理。
 *
 * <p>分批与批数上限由 {@link OutboxRetentionCleaner} 负责（单批 500 行 × 最多 20 批），
 * 这里只决定「清理谁、用哪个时间基准」。
 */
@Component
@RequiredArgsConstructor
public class ContentOutboxCleanupJob {

    private final OutboxRetentionCleaner retentionCleaner;

    @Scheduled(cron = "${stellar.outbox.cleanup-cron:0 15 4 * * *}", zone = "Asia/Shanghai")
    public void cleanup() {
        LocalDateTime now = LocalDateTime.now();
        retentionCleaner.cleanupOutbox("content", now);
        retentionCleaner.cleanupInbox("content", now);
    }
}

package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;

import java.time.LocalDateTime;
import java.util.function.IntUnaryOperator;

/**
 * Outbox / Inbox 保留期清理：有界批量 + 批数上限。
 *
 * <p>{@code t_event_outbox} 保留 {@code retention-days}（默认 7 天）、{@code t_event_inbox} 保留
 * {@code inbox-retention-days}（默认 30 天）。积压大时单条无界 DELETE 会在一个事务里删掉数十万行：
 * 长时间持锁、undo/redo 膨胀、主从延迟，并与每秒一次的 {@link OutboxDispatcher} 认领/状态更新争锁。
 * 因此每次只删一批（{@code cleanup-batch-size}），循环到「删不满一批」为止，
 * 且最多跑 {@code cleanup-max-batches} 批，剩余积压留给下一次调度。
 *
 * <p>与 {@code EmailDispatcher.cleanup} / {@code IdentityDataCleanupJob} 保持同一口径。
 * 不引入分布式租约：每批是独立语句，多实例重复执行只浪费少量 IO；删除本身幂等。
 */
@Slf4j
@RequiredArgsConstructor
public class OutboxRetentionCleaner {

    private final OutboxMapper outboxMapper;
    private final OutboxProperties properties;

    /**
     * 清理某个生产者的过期 Outbox 行（先 SENT 再 FAILED）。
     *
     * @return 本次实际删除的行数
     */
    public int cleanupOutbox(String producer, LocalDateTime now) {
        int sent = drain("outbox:" + producer + ":SENT",
                limit -> outboxMapper.deleteSentBefore(producer,
                        now.minusDays(properties.getRetentionDays()), limit));
        int failed = drain("outbox:" + producer + ":FAILED",
                limit -> outboxMapper.deleteFailedBefore(producer,
                        now.minusDays(properties.getInboxRetentionDays()), limit));
        int skipped = drain("outbox:" + producer + ":SKIPPED",
                limit -> outboxMapper.deleteSkippedBefore(producer,
                        now.minusDays(properties.getRetentionDays()), limit));
        return sent + failed + skipped;
    }

    /**
     * 清理某个消费者的过期 Inbox 行。
     *
     * @return 本次实际删除的行数
     */
    public int cleanupInbox(String consumer, LocalDateTime now) {
        return drain("inbox:" + consumer,
                limit -> outboxMapper.deleteInboxBefore(consumer,
                        now.minusDays(properties.getInboxRetentionDays()), limit));
    }

    /**
     * 逐批删除直到「删不满一批」或到达批数上限。
     *
     * <p>单批抛 {@link DataAccessException}（迁移未执行 / DB 瞬断）只记 warn 并返回已删数，
     * 不向上抛：不能让 SENT 的失败连带饿死 FAILED 与 Inbox 的清理，也不能影响业务请求。
     */
    private int drain(String target, IntUnaryOperator delete) {
        int limit = Math.max(1, properties.getCleanupBatchSize());
        int maxBatches = Math.max(1, properties.getCleanupMaxBatches());
        int total = 0;
        for (int batch = 0; batch < maxBatches; batch++) {
            int deleted;
            try {
                deleted = delete.applyAsInt(limit);
            } catch (DataAccessException e) {
                log.warn("Outbox 保留期清理失败，本轮跳过: target={}, deletedSoFar={}, err={}",
                        target, total, e.getMessage());
                return total;
            }
            total += deleted;
            if (deleted < limit) {
                if (total > 0) {
                    log.info("Outbox 保留期清理完成: target={}, deleted={}", target, total);
                }
                return total;
            }
        }
        log.warn("Outbox 保留期清理达到批数上限，剩余数据留待下次调度: target={}, batches={}, batchSize={}, deleted={}",
                target, maxBatches, limit, total);
        return total;
    }
}

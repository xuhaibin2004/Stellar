package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import io.micrometer.core.instrument.Metrics;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.function.Supplier;

/**
 * 消费端幂等守卫：event_id 与业务动作在同一事务内，动作失败会回滚 inbox 行，
 * 允许 Outbox 重试；重复投递直接跳过。
 */
@RequiredArgsConstructor
public class InboxGuard {

    private final OutboxMapper outboxMapper;

    @Transactional
    public <T> T execute(String consumer, String eventId, Supplier<T> action) {
        if (!StringUtils.hasText(eventId)) {
            return action.get();
        }
        int inserted = outboxMapper.insertIgnoreInbox(consumer, eventId, LocalDateTime.now());
        if (inserted == 0) {
            Metrics.counter("stellar.event.inbox.duplicate", "consumer", consumer).increment();
            return null;
        }
        Metrics.counter("stellar.event.inbox.claimed", "consumer", consumer).increment();
        return action.get();
    }

    @Transactional
    public void execute(String consumer, String eventId, Runnable action) {
        if (!StringUtils.hasText(eventId)) {
            action.run();
            return;
        }
        int inserted = outboxMapper.insertIgnoreInbox(consumer, eventId, LocalDateTime.now());
        if (inserted == 0) {
            Metrics.counter("stellar.event.inbox.duplicate", "consumer", consumer).increment();
            return;
        }
        Metrics.counter("stellar.event.inbox.claimed", "consumer", consumer).increment();
        action.run();
    }
}

package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.List;

/** 业务事件 Outbox 积压与 Inbox 幂等回执规模指标。 */
@Component
public class OutboxMetrics {

    private static final List<String> PRODUCERS = List.of("content", "identity", "governance");
    private static final List<String> CONSUMERS = List.of("identity", "notification", "governance-audit");
    private static final List<String> BACKLOG_STATUSES = List.of("PENDING", "SENDING", "FAILED");

    public OutboxMetrics(OutboxMapper outboxMapper, MeterRegistry registry) {
        for (String producer : PRODUCERS) {
            for (String status : BACKLOG_STATUSES) {
                Gauge.builder("stellar.event.outbox.backlog", outboxMapper,
                                mapper -> mapper.countByStatus(producer, status))
                        .tag("producer", producer)
                        .tag("status", status)
                        .description("业务事件 Outbox 当前积压量")
                        .register(registry);
            }
        }
        for (String consumer : CONSUMERS) {
            Gauge.builder("stellar.event.inbox.receipts", outboxMapper,
                            mapper -> mapper.countInbox(consumer))
                    .tag("consumer", consumer)
                    .description("Inbox 已处理的幂等回执数量")
                    .register(registry);
        }
    }
}

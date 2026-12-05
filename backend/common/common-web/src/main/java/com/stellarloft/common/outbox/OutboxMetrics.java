package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 业务事件 Outbox 积压与 Inbox 幂等回执规模指标。
 *
 * <p><b>按服务注册</b>：拆库后 {@code t_event_outbox} / {@code t_event_inbox} 是各库独立的表，
 * notification / mail 甚至不建 outbox。因此采集范围必须来自
 * {@code stellar.outbox.metrics-producers} / {@code metrics-consumers}（默认空 = 不注册），
 * 而不是写死全站队列列表——否则缺表的服务在 JMX / Prometheus 采集时会被 SQL 异常刷屏，
 * 有表的服务也会采到一堆本域不存在的假零值。
 *
 * <p><b>缺表兜底</b>：即便配置写错，Gauge 取值时也捕获 {@link DataAccessException} 返回 0，
 * 并只告警一次（避免每次采集刷日志）。指标不可用不应拖垮应用。
 */
@Slf4j
public class OutboxMetrics {

    private static final List<String> BACKLOG_STATUSES = List.of("PENDING", "SENDING", "FAILED");

    /** 已告警过的指标键，避免缺表时每次 scrape 都写一条 WARN */
    private final Set<String> warned = ConcurrentHashMap.newKeySet();

    public OutboxMetrics(OutboxMapper outboxMapper, OutboxProperties properties, MeterRegistry registry) {
        for (String producer : nullSafe(properties.getMetricsProducers())) {
            for (String status : BACKLOG_STATUSES) {
                String metricKey = "backlog/" + producer + "/" + status;
                Gauge.builder("stellar.event.outbox.backlog", outboxMapper,
                                mapper -> countQuietly(metricKey, () -> mapper.countByStatus(producer, status)))
                        .tag("producer", producer)
                        .tag("status", status)
                        .description("业务事件 Outbox 当前积压量")
                        .register(registry);
            }
        }
        for (String consumer : nullSafe(properties.getMetricsConsumers())) {
            String metricKey = "inbox/" + consumer;
            Gauge.builder("stellar.event.inbox.receipts", outboxMapper,
                            mapper -> countQuietly(metricKey, () -> mapper.countInbox(consumer)))
                    .tag("consumer", consumer)
                    .description("Inbox 已处理的幂等回执数量")
                    .register(registry);
        }
    }

    private double countQuietly(String metricKey, Supplier<Integer> query) {
        try {
            return query.get();
        } catch (DataAccessException e) {
            if (warned.add(metricKey)) {
                log.warn("Outbox 指标采集失败（本域可能没有该表），按 0 上报: {} - {}",
                        metricKey, e.getMostSpecificCause().getMessage());
            }
            return 0d;
        }
    }

    private static List<String> nullSafe(List<String> values) {
        return values == null ? List.of() : values;
    }
}

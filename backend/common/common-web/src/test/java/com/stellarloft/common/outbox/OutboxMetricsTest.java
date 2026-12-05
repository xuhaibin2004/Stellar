package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Outbox 指标注册范围与缺表兜底（垂直拆分 Phase 5 P0-3）。
 *
 * <p>拆库后 {@code t_event_outbox} / {@code t_event_inbox} 是各库独立的表，
 * notification / mail 不建 outbox。指标必须按服务配置注册，缺表时返回 0 而不是抛异常。
 */
class OutboxMetricsTest {

    @Test
    void exposesBacklogAndInboxReceiptsWithBoundedTags() {
        OutboxMapper mapper = mock(OutboxMapper.class);
        when(mapper.countByStatus("content", "PENDING")).thenReturn(4);
        when(mapper.countInbox("content")).thenReturn(9);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        new OutboxMetrics(mapper, properties(List.of("content"), List.of("content")), registry);

        assertThat(registry.get("stellar.event.outbox.backlog")
                .tags("producer", "content", "status", "PENDING").gauge().value()).isEqualTo(4);
        assertThat(registry.get("stellar.event.inbox.receipts")
                .tags("consumer", "content").gauge().value()).isEqualTo(9);
    }

    @Test
    @DisplayName("空配置不注册任何 Gauge（notification / mail 没有 outbox 表）")
    void registersNothingWhenScopeIsEmpty() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        new OutboxMetrics(mock(OutboxMapper.class), properties(List.of(), List.of()), registry);

        assertThat(registry.find("stellar.event.outbox.backlog").gauges()).isEmpty();
        assertThat(registry.find("stellar.event.inbox.receipts").gauges()).isEmpty();
    }

    @Test
    @DisplayName("缺表抛 DataAccessException 时指标按 0 上报，不把采集线程打崩")
    void swallowsDataAccessExceptionAndReportsZero() {
        OutboxMapper mapper = mock(OutboxMapper.class);
        when(mapper.countByStatus("identity", "PENDING"))
                .thenThrow(new DataAccessResourceFailureException("Table \"T_EVENT_OUTBOX\" not found"));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        new OutboxMetrics(mapper, properties(List.of("identity"), List.of()), registry);

        assertThat(registry.get("stellar.event.outbox.backlog")
                .tags("producer", "identity", "status", "PENDING").gauge().value()).isZero();
    }

    private static OutboxProperties properties(List<String> producers, List<String> consumers) {
        OutboxProperties properties = new OutboxProperties();
        properties.setMetricsProducers(producers);
        properties.setMetricsConsumers(consumers);
        return properties;
    }
}

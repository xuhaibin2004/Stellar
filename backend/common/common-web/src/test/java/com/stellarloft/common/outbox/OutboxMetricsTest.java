package com.stellarloft.common.outbox;

import com.stellarloft.common.outbox.map.OutboxMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OutboxMetricsTest {

    @Test
    void exposesBacklogAndInboxReceiptsWithBoundedTags() {
        OutboxMapper mapper = mock(OutboxMapper.class);
        when(mapper.countByStatus("content", "PENDING")).thenReturn(4);
        when(mapper.countInbox("notification")).thenReturn(9);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        new OutboxMetrics(mapper, registry);

        assertThat(registry.get("stellar.event.outbox.backlog")
                .tags("producer", "content", "status", "PENDING").gauge().value()).isEqualTo(4);
        assertThat(registry.get("stellar.event.inbox.receipts")
                .tags("consumer", "notification").gauge().value()).isEqualTo(9);
    }
}

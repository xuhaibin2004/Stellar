package com.stellarloft.governance.listener;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.event.ReportResolvedEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEventForwarderTest {

    private final OutboxWriter outboxWriter = mock(OutboxWriter.class);
    private final NotificationEventForwarder forwarder = new NotificationEventForwarder(outboxWriter);

    @Test
    void recordsReviewedAndReportResolvedRows() {
        forwarder.onContentReviewed(
                new ContentReviewedEvent("POST", 11L, 22L, "标题", true, null, 11L, null, null));
        forwarder.onReportResolved(new ReportResolvedEvent(33L, 44L, 55L, true, "标题"));

        ArgumentCaptor<Object> payloads = ArgumentCaptor.forClass(Object.class);
        verify(outboxWriter, times(2)).append(any(), any(), any(), any(), payloads.capture());
        assertThat(payloads.getAllValues().get(0)).isInstanceOf(ContentReviewedEvent.class);
        assertThat(payloads.getAllValues().get(1)).isInstanceOf(ReportResolvedEvent.class);
    }

    @Test
    void outboxFailurePropagates() {
        when(outboxWriter.append(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> forwarder.onReportResolved(
                new ReportResolvedEvent(33L, 44L, 55L, true, "标题")))
                .isInstanceOf(IllegalStateException.class);
    }
}

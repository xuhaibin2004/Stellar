package com.stellarloft.content.client;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.moderation.api.AuditRecordRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FeignAuditRecorderTest {

    private final OutboxWriter outboxWriter = mock(OutboxWriter.class);
    private final FeignAuditRecorder recorder = new FeignAuditRecorder(outboxWriter);

    @Test
    void writesAuditOutboxRow() {
        recorder.record(1L, "TAG_RENAME", "TAG", 2L, "a -> b");

        ArgumentCaptor<AuditRecordRequest> captor = ArgumentCaptor.forClass(AuditRecordRequest.class);
        verify(outboxWriter).append(eq("content"), eq("MODERATION_AUDIT"), eq("AUDIT"),
                eq("audit:TAG:2"), captor.capture());
        assertThat(captor.getValue().action()).isEqualTo("TAG_RENAME");
    }

    @Test
    void propagatesOutboxFailure() {
        when(outboxWriter.append(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> recorder.record(1L, "TAG_RENAME", "TAG", 2L, "a -> b"))
                .isInstanceOf(IllegalStateException.class);
    }
}

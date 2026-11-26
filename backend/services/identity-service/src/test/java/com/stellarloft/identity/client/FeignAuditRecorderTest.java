package com.stellarloft.identity.client;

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
        recorder.record(1L, "USER_FORCE_LOGOUT", "USER", 2L, "revoked=1");

        ArgumentCaptor<AuditRecordRequest> captor = ArgumentCaptor.forClass(AuditRecordRequest.class);
        verify(outboxWriter).append(eq("identity"), eq("MODERATION_AUDIT"), eq("AUDIT"),
                eq("audit:USER:2"), captor.capture());
        assertThat(captor.getValue().operatorId()).isEqualTo(1L);
        assertThat(captor.getValue().action()).isEqualTo("USER_FORCE_LOGOUT");
    }

    @Test
    void propagatesOutboxFailure() {
        when(outboxWriter.append(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> recorder.record(1L, "USER_FORCE_LOGOUT", "USER", 2L, "revoked=1"))
                .isInstanceOf(IllegalStateException.class);
    }
}

package com.stellarloft.common.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.outbox.map.OutboxMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxWriterTest {

    private final OutboxMapper outboxMapper = mock(OutboxMapper.class);
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void appendsSerializedMessageWithGeneratedEventId() {
        when(outboxMapper.insert(any(OutboxMessage.class))).thenReturn(1);
        OutboxWriter writer = new OutboxWriter(outboxMapper, objectMapper);

        String eventId = writer.append("content", "NOTIFICATION_EVENT", "POST_LIKED",
                "notif:user:7", Map.of("postId", 11L));

        ArgumentCaptor<OutboxMessage> captor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outboxMapper).insert(captor.capture());
        OutboxMessage message = captor.getValue();
        assertThat(eventId).isNotBlank();
        assertThat(message.getEventId()).isEqualTo(eventId);
        assertThat(message.getProducer()).isEqualTo("content");
        assertThat(message.getTopic()).isEqualTo("NOTIFICATION_EVENT");
        assertThat(message.getEventType()).isEqualTo("POST_LIKED");
        assertThat(message.getAggregateKey()).isEqualTo("notif:user:7");
        assertThat(message.getPayload()).contains("\"postId\":11");
        assertThat(message.getNextRetryAt()).isNotNull();
        assertThat(message.getCreatedAt()).isNotNull();
    }

    @Test
    void rejectsBlankAggregateKeyBeforeInsert() {
        OutboxWriter writer = new OutboxWriter(outboxMapper, objectMapper);
        assertThatThrownBy(() -> writer.append("content", "T", "E", " ", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        verify(outboxMapper, never()).insert(any());
    }

    @Test
    void usesSuppliedEventIdForDeterministicDedupe() {
        when(outboxMapper.insert(any(OutboxMessage.class))).thenReturn(1);
        OutboxWriter writer = new OutboxWriter(outboxMapper, objectMapper);

        String eventId = writer.append("identity", "ACCOUNT_NOTICE", "FORCE_LOGOUT",
                "user:7", Map.of("dedupeKey", "event-1"), "event-1");

        ArgumentCaptor<OutboxMessage> captor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outboxMapper).insert(captor.capture());
        assertThat(eventId).isEqualTo("event-1");
        assertThat(captor.getValue().getEventId()).isEqualTo("event-1");
        assertThat(captor.getValue().getPayload()).contains("\"dedupeKey\":\"event-1\"");
    }

    @Test
    void serializationFailureDoesNotInsertRow() throws Exception {
        ObjectMapper failingMapper = mock(ObjectMapper.class);
        when(failingMapper.writeValueAsString(any()))
                .thenThrow(new JsonProcessingException("boom") {
                });
        OutboxWriter writer = new OutboxWriter(outboxMapper, failingMapper);

        assertThatThrownBy(() -> writer.append("content", "T", "E", "k", Map.of()))
                .isInstanceOf(IllegalStateException.class);

        verify(outboxMapper, never()).insert(any());
    }

    @Test
    void insertFailurePropagatesToRollbackBusinessTransaction() {
        when(outboxMapper.insert(any(OutboxMessage.class))).thenReturn(0);
        OutboxWriter writer = new OutboxWriter(outboxMapper, objectMapper);

        assertThatThrownBy(() -> writer.append("content", "T", "E", "k", Map.of()))
                .isInstanceOf(IllegalStateException.class);
    }
}

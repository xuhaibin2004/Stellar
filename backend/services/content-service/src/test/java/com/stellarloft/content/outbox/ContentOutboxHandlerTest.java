package com.stellarloft.content.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.outbox.OutboxDispatchException;
import com.stellarloft.common.outbox.OutboxMessage;
import com.stellarloft.content.client.IdentityCommandFeignApi;
import com.stellarloft.content.client.ModerationAuditFeignApi;
import com.stellarloft.content.client.NotificationEventFeignApi;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import com.stellarloft.moderation.api.AuditRecordRequest;
import com.stellarloft.notification.api.NotificationEventEnvelope;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContentOutboxHandlerTest {

    private final IdentityCommandFeignApi identityApi = mock(IdentityCommandFeignApi.class);
    private final NotificationEventFeignApi notificationApi = mock(NotificationEventFeignApi.class);
    private final ModerationAuditFeignApi auditApi = mock(ModerationAuditFeignApi.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ContentOutboxHandler handler =
            new ContentOutboxHandler(identityApi, notificationApi, auditApi, objectMapper);

    @Test
    void identityCommandPassesOutboxEventIdAsIdempotencyHeader() throws Exception {
        UserInteractionSyncEvent.AdjustPostCount payload =
                new UserInteractionSyncEvent.AdjustPostCount(7L, 1);
        when(identityApi.adjustPostCount(eq("event-1"), eq(7L), eq(1)))
                .thenReturn(ApiResponse.ok());
        OutboxMessage message = message("IDENTITY_COMMAND", "AdjustPostCount", payload);

        handler.dispatch(message);

        verify(identityApi).adjustPostCount("event-1", 7L, 1);
    }

    @Test
    void notificationEventCarriesEventIdInsideEnvelope() throws Exception {
        when(notificationApi.forward(any())).thenReturn(ApiResponse.ok(true));
        OutboxMessage message = message("NOTIFICATION_EVENT", "COMMENT_CREATED",
                new com.stellarloft.content.event.CommentCreatedEvent(1L, "title", 2L, 3L, 4L, false));

        handler.dispatch(message);

        ArgumentCaptor<NotificationEventEnvelope> captor =
                ArgumentCaptor.forClass(NotificationEventEnvelope.class);
        verify(notificationApi).forward(captor.capture());
        assertThat(captor.getValue().eventId()).isEqualTo("event-1");
        assertThat(captor.getValue().type()).isEqualTo("COMMENT_CREATED");
    }

    @Test
    void auditCommandPassesEventIdToGovernance() throws Exception {
        when(auditApi.recordAudit(eq("event-1"), any())).thenReturn(ApiResponse.ok());
        OutboxMessage message = message("MODERATION_AUDIT", "AUDIT",
                new AuditRecordRequest(1L, "TAG_RENAME", "TAG", 2L, "a -> b"));

        handler.dispatch(message);

        verify(auditApi).recordAudit(eq("event-1"), any());
    }

    @Test
    void unknownTopicIsPermanentFailure() throws Exception {
        OutboxMessage message = message("UNKNOWN", "X", java.util.Map.of());

        assertThatThrownBy(() -> handler.dispatch(message))
                .isInstanceOf(OutboxDispatchException.class)
                .satisfies(error -> assertThat(((OutboxDispatchException) error).isRetryable()).isFalse());
    }

    private OutboxMessage message(String topic, String type, Object payload) throws Exception {
        OutboxMessage message = new OutboxMessage();
        message.setEventId("event-1");
        message.setTopic(topic);
        message.setEventType(type);
        message.setPayload(objectMapper.writeValueAsString(payload));
        return message;
    }
}

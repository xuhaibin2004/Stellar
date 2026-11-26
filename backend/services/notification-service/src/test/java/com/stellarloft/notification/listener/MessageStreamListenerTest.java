package com.stellarloft.notification.listener;

import com.stellarloft.notification.event.DirectMessageSentEvent;
import com.stellarloft.notification.service.NotificationStreamService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class MessageStreamListenerTest {

    private final NotificationStreamService streamService = mock(NotificationStreamService.class);
    private final MessageStreamListener listener = new MessageStreamListener(streamService);

    @Test
    void nullPayloadFieldsAreAllowedAndBlankNicknameFallsBack() {
        listener.onMessageSent(new DirectMessageSentEvent(9L, null, 3L, null, " ", null, null, 0));

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(streamService).push(eq(9L), eq(MessageStreamListener.MESSAGE_EVENT), payload.capture());
        assertThat(payload.getValue()).isInstanceOf(Map.class);
        Map<?, ?> frame = (Map<?, ?>) payload.getValue();
        assertThat(frame.get("senderNickname")).isEqualTo("用户");
        assertThat(frame.get("conversationId")).isNull();
        assertThat(frame.get("senderId")).isNull();
        assertThat(frame.get("preview")).isNull();
        assertThat(frame.get("createdAt")).isNull();
    }
}

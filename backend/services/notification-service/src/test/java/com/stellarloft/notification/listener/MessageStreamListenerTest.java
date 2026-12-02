package com.stellarloft.notification.listener;

import com.stellarloft.notification.event.DirectMessageRecalledEvent;
import com.stellarloft.notification.event.DirectMessageSentEvent;
import com.stellarloft.notification.event.DirectMessageUnreadSyncEvent;
import com.stellarloft.notification.service.NotificationStreamService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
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

    @Test
    void recallFrameIsPushedToReceiverAndSenderWithOwnUnreadCounts() {
        listener.onMessageRecalled(new DirectMessageRecalledEvent(
                9L, 5L, 77L, 1001L, LocalDateTime.of(2026, 11, 29, 12, 0),
                2, 0, true, "该消息已撤回"));

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(streamService).push(eq(9L), eq(MessageStreamListener.MESSAGE_RECALLED_EVENT), payload.capture());
        verify(streamService).push(eq(5L), eq(MessageStreamListener.MESSAGE_RECALLED_EVENT), payload.capture());
        // 接收者帧带接收者未读数，发送者帧带发送者未读数
        Map<?, ?> receiverFrame = (Map<?, ?>) payload.getAllValues().get(0);
        Map<?, ?> senderFrame = (Map<?, ?>) payload.getAllValues().get(1);
        assertThat(receiverFrame.get("unreadCount")).isEqualTo(2);
        assertThat(senderFrame.get("unreadCount")).isEqualTo(0);
        assertThat(receiverFrame.get("messageId")).isEqualTo(1001L);
        assertThat(receiverFrame.get("wasLastMessage")).isEqualTo(true);
        assertThat(receiverFrame.get("lastMessagePreview")).isEqualTo("该消息已撤回");
        assertThat(receiverFrame.get("recalledAt")).isNotNull();
    }

    @Test
    void unreadSyncFrameIsPushedOnlyToOperator() {
        listener.onUnreadSync(new DirectMessageUnreadSyncEvent(5L, 77L, 1));

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        // 单向操作严禁打扰对方：只推给操作者一个用户
        verify(streamService).push(eq(5L), eq(MessageStreamListener.MESSAGE_UNREAD_EVENT), payload.capture());
        Map<?, ?> frame = (Map<?, ?>) payload.getValue();
        assertThat(frame.get("conversationId")).isEqualTo(77L);
        assertThat(frame.get("totalUnreadCount")).isEqualTo(1);
    }
}

package com.stellarloft.notification.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.notification.service.NotificationStreamService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.Message;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SsePushSubscriberTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final NotificationStreamService streamService = mock(NotificationStreamService.class);
    private final SsePushSubscriber subscriber = new SsePushSubscriber(objectMapper, streamService);

    @Test
    void broadcastFrameFansOutToLocalConnectionsOfAllUsers() throws Exception {
        subscriber.onMessage(message(serialized(new RedisSsePushPublisher.SsePushMessage(
                null, "announcement_popup", "{\"announcementId\":1}", true))), null);

        verify(streamService).deliverBroadcast("announcement_popup", "{\"announcementId\":1}");
    }

    @Test
    void directedFrameDeliversToRecipientConnectionsOnly() throws Exception {
        subscriber.onMessage(message(serialized(new RedisSsePushPublisher.SsePushMessage(
                9L, "notification", "{\"count\":3}", false))), null);

        verify(streamService).deliver(9L, "notification", "{\"count\":3}");
    }

    @Test
    void legacyFrameWithoutRecipientIsDroppedQuietly() throws Exception {
        // 3 参兼容构造：broadcast 缺省 false，旧消息向后兼容
        RedisSsePushPublisher.SsePushMessage legacy =
                new RedisSsePushPublisher.SsePushMessage(null, "announcement_popup", "{}");
        assertThat(legacy.broadcast()).isFalse();

        subscriber.onMessage(message(serialized(legacy)), null);

        verifyNoInteractions(streamService);
    }

    @Test
    void malformedFrameDoesNotBreakTheSubscriptionThread() {
        assertThatCode(() -> subscriber.onMessage(message("{not-json"), null))
                .doesNotThrowAnyException();

        verifyNoInteractions(streamService);
    }

    private Message message(String body) {
        Message message = mock(Message.class);
        when(message.getBody()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        return message;
    }

    private String serialized(Object pushMessage) throws Exception {
        return objectMapper.writeValueAsString(pushMessage);
    }
}

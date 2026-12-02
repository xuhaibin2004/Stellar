package com.stellarloft.notification.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.notification.service.NotificationStreamService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RedisSsePushPublisherTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisSsePushPublisher publisher =
            new RedisSsePushPublisher(redis, new ObjectMapper());

    @Test
    void publishesToRedisChannelWhenAvailable() {
        publisher.publish(9L, "notification", "{\"unreadCount\":1}");

        verify(redis).convertAndSend(eq(RedisSsePushPublisher.CHANNEL), anyString());
    }

    @Test
    void publishFailureThrowsSoInternalRpcCanBeRetried() {
        doThrow(new RuntimeException("redis connection refused"))
                .when(redis).convertAndSend(anyString(), anyString());

        assertThatThrownBy(() -> publisher.publish(9L, "notification", "{}"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void disconnectControlFrameAllowsNullPayload() {
        publisher.publish(9L, NotificationStreamService.DISCONNECT_EVENT, null);

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(redis).convertAndSend(eq(RedisSsePushPublisher.CHANNEL), message.capture());
        assertThat(message.getValue())
                .contains("\"event\":\"disconnect\"")
                .contains("\"jsonPayload\":null");
    }

    @Test
    void broadcastPublishesSiteWideFrameWithoutRecipient() {
        publisher.publishBroadcast("announcement_popup", "{\"announcementId\":1}");

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(redis).convertAndSend(eq(RedisSsePushPublisher.CHANNEL), message.capture());
        assertThat(message.getValue())
                .contains("\"recipientId\":null")
                .contains("\"broadcast\":true")
                .contains("\"event\":\"announcement_popup\"");
    }

    @Test
    void broadcastFailureThrowsSoInternalRpcCanBeRetried() {
        doThrow(new RuntimeException("redis connection refused"))
                .when(redis).convertAndSend(anyString(), anyString());

        assertThatThrownBy(() -> publisher.publishBroadcast("announcement_popup", "{}"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }
}

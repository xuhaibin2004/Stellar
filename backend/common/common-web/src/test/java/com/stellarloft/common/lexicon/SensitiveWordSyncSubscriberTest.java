package com.stellarloft.common.lexicon;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.Message;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SensitiveWordSyncSubscriberTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SensitiveWordSyncCoordinator coordinator = mock(SensitiveWordSyncCoordinator.class);
    private final SensitiveWordSyncSubscriber subscriber =
            new SensitiveWordSyncSubscriber(objectMapper, coordinator);

    @Test
    @DisplayName("正常信号：版本号与原因原样转交协调器")
    void forwardsSignalToCoordinator() {
        subscriber.onMessage(message("{\"version\":\"7\",\"publishedAt\":\"2026-12-01T00:00:00\","
                + "\"reason\":\"SENSITIVE_WORD_CREATE\"}"), null);

        // JacksonConfig 把 long 序列化成字符串，所以载荷里是 "7"；这里顺带守着 String→long 的强转
        verify(coordinator).onSignal(7L, "SENSITIVE_WORD_CREATE");
    }

    @Test
    @DisplayName("坏 JSON 只忽略，不抛异常、不转发——一条坏帧不能打断整条订阅链路")
    void brokenJsonIsIgnored() {
        assertThatCode(() -> subscriber.onMessage(message("{\"version\":"), null))
                .doesNotThrowAnyException();
        assertThatCode(() -> subscriber.onMessage(message("not-a-json"), null))
                .doesNotThrowAnyException();
        assertThatCode(() -> subscriber.onMessage(message(""), null))
                .doesNotThrowAnyException();

        verifyNoInteractions(coordinator);
    }

    @Test
    @DisplayName("null 消息与 null 体直接返回")
    void nullMessageIsIgnored() {
        Message nullBody = mock(Message.class);
        when(nullBody.getBody()).thenReturn(null);

        assertThatCode(() -> {
            subscriber.onMessage(null, null);
            subscriber.onMessage(nullBody, null);
        }).doesNotThrowAnyException();

        verify(coordinator, never()).onSignal(anyLong(), anyString());
    }

    private static Message message(String body) {
        Message message = mock(Message.class);
        when(message.getBody()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        return message;
    }
}

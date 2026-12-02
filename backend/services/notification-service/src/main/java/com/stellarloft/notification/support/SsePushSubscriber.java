package com.stellarloft.notification.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.notification.service.NotificationStreamService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;

import java.nio.charset.StandardCharsets;

/**
 * 订阅 {@value RedisSsePushPublisher#CHANNEL}，把广播事件投递给本实例持有的 SSE 连接。
 *
 * <p>broadcast=true 的全站帧（如 announcement_popup）对所有本机连接扇出；
 * 否则按 recipientId 定向投递。解析失败只记 debug：一条坏消息不应打断订阅线程。
 */
@Slf4j
@RequiredArgsConstructor
public class SsePushSubscriber implements MessageListener {

    private final ObjectMapper objectMapper;
    private final NotificationStreamService notificationStreamService;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            RedisSsePushPublisher.SsePushMessage push =
                    objectMapper.readValue(body, RedisSsePushPublisher.SsePushMessage.class);
            if (push.broadcast()) {
                notificationStreamService.deliverBroadcast(push.event(), push.jsonPayload());
            } else if (push.recipientId() != null) {
                notificationStreamService.deliver(push.recipientId(), push.event(), push.jsonPayload());
            }
        } catch (Exception e) {
            log.debug("SSE 广播消息解析失败，已忽略: {}", e.getMessage());
        }
    }
}

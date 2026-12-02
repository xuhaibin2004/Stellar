package com.stellarloft.notification.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.concurrent.atomic.AtomicLong;

/** Redis Pub/Sub 只负责在线 SSE 广播；数据库通知与 Outbox 才是可靠通道。 */
@Slf4j
public class RedisSsePushPublisher implements SsePushPublisher {

    public static final String CHANNEL = "stellar:sse:push";
    private static final long WARN_INTERVAL_MILLIS = 60_000L;

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final AtomicLong lastWarnAt = new AtomicLong(0L);

    public RedisSsePushPublisher(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public void publish(Long recipientId, String event, String jsonPayload) {
        send(new SsePushMessage(recipientId, event, jsonPayload, false));
    }

    @Override
    public void publishBroadcast(String event, String jsonPayload) {
        send(new SsePushMessage(null, event, jsonPayload, true));
    }

    private void send(SsePushMessage message) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(message);
        } catch (JsonProcessingException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "SSE 广播消息序列化失败");
        }
        try {
            redis.convertAndSend(CHANNEL, payload);
        } catch (RuntimeException e) {
            warnOnce(e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "SSE 广播发布失败，请稍后重试");
        }
    }

    private void warnOnce(RuntimeException e) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarnAt.compareAndSet(last, now)) {
            log.warn("Redis SSE 广播不可用，可靠通知仍由数据库与 Outbox 保证: {}", e.getMessage());
        }
    }

    /**
     * @param recipientId 定向用户 ID；全站广播为 null
     * @param broadcast   true 表示全站广播，订阅端忽略 recipientId 直接全连接扇出
     */
    public record SsePushMessage(Long recipientId, String event, String jsonPayload, boolean broadcast) {

        /** 反序列化缺省 broadcast=false，旧消息向后兼容 */
        public SsePushMessage(Long recipientId, String event, String jsonPayload) {
            this(recipientId, event, jsonPayload, false);
        }
    }
}

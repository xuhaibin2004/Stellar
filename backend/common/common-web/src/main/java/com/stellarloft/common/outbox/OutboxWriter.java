package com.stellarloft.common.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.outbox.map.OutboxMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 事务性 Outbox 写入器。
 *
 * <p>必须在业务写事务内调用：插入与业务数据同提交、同回滚。没有活动事务时按自动提交写入，
 * 适用于确实没有本地写操作的通知型事件。
 */
@Slf4j
@RequiredArgsConstructor
public class OutboxWriter {

    private final OutboxMapper outboxMapper;
    private final ObjectMapper objectMapper;

    /**
     * @return 事件 ID（消费端幂等键，同时通过 X-Event-Id 传给下游）
     */
    public String append(String producer, String topic, String eventType,
                         String aggregateKey, Object payload) {
        return append(producer, topic, eventType, aggregateKey, payload, UUID.randomUUID().toString());
    }

    /** 使用调用方指定的事件 ID，便于投递重试与下游幂等键保持一致。 */
    public String append(String producer, String topic, String eventType,
                         String aggregateKey, Object payload, String eventId) {
        if (!StringUtils.hasText(producer) || !StringUtils.hasText(topic)
                || !StringUtils.hasText(eventType) || !StringUtils.hasText(aggregateKey)) {
            throw new IllegalArgumentException("Outbox producer、topic、eventType 和 aggregateKey 均不能为空");
        }
        if (!StringUtils.hasText(eventId)) {
            throw new IllegalArgumentException("Outbox eventId 不能为空");
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            // 序列化失败属于编程错误，必须让业务事务回滚，避免静默丢事件
            throw new IllegalStateException("Outbox 事件序列化失败: topic=" + topic + ", type=" + eventType, e);
        }
        LocalDateTime now = LocalDateTime.now();
        OutboxMessage message = new OutboxMessage();
        message.setEventId(eventId);
        message.setProducer(producer);
        message.setTopic(topic);
        message.setEventType(eventType);
        message.setAggregateKey(aggregateKey);
        message.setPayload(json);
        message.setNextRetryAt(now);
        message.setCreatedAt(now);
        message.setUpdatedAt(now);
        if (outboxMapper.insert(message) != 1) {
            throw new IllegalStateException("Outbox 事件写入失败: topic=" + topic + ", type=" + eventType);
        }
        log.debug("Outbox 事件已登记: id={}, topic={}, type={}", eventId, topic, eventType);
        return eventId;
    }
}

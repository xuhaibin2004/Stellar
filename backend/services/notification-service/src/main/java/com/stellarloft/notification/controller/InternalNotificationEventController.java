package com.stellarloft.notification.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.outbox.InboxGuard;
import com.stellarloft.notification.api.NotificationEventEnvelope;
import com.stellarloft.notification.api.NotificationEventTypes;
import com.stellarloft.notification.service.NotificationEventProcessor;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 通知事件内部接收端点：供 content / identity / governance 的 Outbox relay 投递。
 *
 * <p>同步幂等消费：按 event_id 写入 Inbox 并执行通知落库，任一步失败整个事务回滚，
 * relay 会重试；邮件与 SSE 在事务提交后执行。
 */
@Slf4j
@Hidden
@RestController
@RequestMapping("/internal/notification-events")
@RequiredArgsConstructor
public class InternalNotificationEventController {

    private final ObjectMapper objectMapper;
    private final NotificationEventProcessor processor;
    private final InboxGuard inboxGuard;

    @PostMapping
    public ApiResponse<Boolean> forward(@RequestBody NotificationEventEnvelope envelope) {
        Class<?> eventClass = NotificationEventTypes.eventClassOf(envelope.type());
        if (eventClass == null) {
            log.warn("未知通知事件类型，忽略转发: type={}", envelope.type());
            return ApiResponse.ok(false);
        }
        Object event;
        try {
            event = objectMapper.readValue(envelope.payload(), eventClass);
        } catch (JsonProcessingException e) {
            log.warn("通知事件载荷反序列化失败: type={}", envelope.type(), e);
            return ApiResponse.ok(false);
        }
        inboxGuard.execute("notification", envelope.eventId(),
                () -> processor.process(envelope.type(), event));
        return ApiResponse.ok(true);
    }
}

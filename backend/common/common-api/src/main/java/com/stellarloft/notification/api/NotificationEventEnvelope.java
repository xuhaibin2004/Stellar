package com.stellarloft.notification.api;

/**
 * 通知事件信封：跨服务转发通知事件的统一载体。
 *
 * <p>背景：content / identity / governance 在各自 JVM 内用 {@code ApplicationEventPublisher}
 * 发布通知事件，而 notification-service 是独立进程——Spring 事件跨不了进程，仓库里也没有 MQ。
 * 因此生产方服务用「事务提交后监听器 + Feign」把事件转发到 notification 的
 * {@code POST /internal/notification-events}，notification 端反序列化后在本进程内重新发布，
 * 复用既有的监听器 / 偏好过滤 / 去重 / 邮件 / SSE 全链路。
 *
 * <p>payload 是事件 record 的 JSON 字符串（保持字符串，避免两端 ObjectMapper 配置差异）；
 * type 取值见 {@link NotificationEventTypes}。转发是 fire-and-forget：通知投递失败只记日志，
 * 绝不影响业务事务。
 *
 * @param eventId 事件唯一 ID（消费端幂等键，由 Outbox 生成）
 * @param type    事件类型标识（{@link NotificationEventTypes} 常量）
 * @param payload 事件 record 的 JSON 序列化结果
 */
public record NotificationEventEnvelope(String eventId, String type, String payload) {
}

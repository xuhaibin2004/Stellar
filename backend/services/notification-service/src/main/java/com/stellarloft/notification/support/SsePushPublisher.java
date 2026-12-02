package com.stellarloft.notification.support;

/**
 * SSE 事件的分发口：把「本实例连接表」与「跨实例广播」解耦。
 *
 * <p>没有实现时（{@code stellar.redis.enabled=false}）由
 * {@link com.stellarloft.notification.service.NotificationStreamService} 直接投递到本地连接；
 * 有 Redis 时实现为 Pub/Sub 广播，各实例收到后各自投递给本机连接。
 */
public interface SsePushPublisher {

    /**
     * 广播一条事件给某个用户的全部在线连接（可能分布在多个实例上）。
     *
     * @param recipientId 接收者用户 ID
     * @param event       SSE 事件名（notification / message …）
     * @param jsonPayload 已序列化的 JSON 字符串
     */
    void publish(Long recipientId, String event, String jsonPayload);

    /**
     * 全站广播：投递给全部实例的全部在线连接，recipientId 为空、broadcast=true。
     *
     * @param event       SSE 事件名（announcement_popup …）
     * @param jsonPayload 已序列化的 JSON 字符串
     */
    void publishBroadcast(String event, String jsonPayload);
}

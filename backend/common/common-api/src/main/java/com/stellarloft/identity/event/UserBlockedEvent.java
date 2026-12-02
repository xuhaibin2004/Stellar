package com.stellarloft.identity.event;

/**
 * 用户拉黑成功事件（事务内发布，由通知侧 Outbox 异步消费）。
 *
 * <p>仅在真正新增 t_user_block 行时发布；重复拉黑与唯一键冲突不发布。
 */
public record UserBlockedEvent(Long blockerId, Long blockedId) {
}

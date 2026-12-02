package com.stellarloft.notification.event;

import java.time.LocalDateTime;

/**
 * 私信撤回事件（事务内发布，提交后由 notification 模块推送 SSE 帧）。
 *
 * <p>推送范围：接收者 + 发送者（发送者多端同步「你撤回了一条消息」）。
 * 两个未读数字段分别对应两端的语境，监听器按推送对象取用，避免监听器查库。
 *
 * @param receiverId          接收者
 * @param senderId            发送者（撤回操作者）
 * @param conversationId      会话 ID
 * @param messageId           被撤回的消息 ID
 * @param recalledAt          撤回时间
 * @param receiverUnreadCount 撤回后接收者的全站私信未读数（原未读消息被撤回时已扣减）
 * @param senderUnreadCount   撤回后发送者的全站私信未读数
 * @param wasLastMessage      被撤回的是否为会话末条（决定前端是否刷新会话摘要）
 * @param lastMessagePreview  末条为撤回消息时的占位文案（非末条为 null）
 */
public record DirectMessageRecalledEvent(
        Long receiverId,
        Long senderId,
        Long conversationId,
        Long messageId,
        LocalDateTime recalledAt,
        int receiverUnreadCount,
        int senderUnreadCount,
        boolean wasLastMessage,
        String lastMessagePreview) {
}

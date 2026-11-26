package com.stellarloft.notification.event;

import java.time.LocalDateTime;

/**
 * 私信发送事件（事务内发布，提交后由 notification 模块推送 SSE 帧）。
 *
 * <p>只带推送需要的字段：notification 模块只依赖本 record，不依赖 message 的 Service；
 * unreadCount 为发送后接收者的全站私信未读数（事务内查询，计数器已更新）。
 *
 * @param receiverId     接收者
 * @param conversationId 会话 ID
 * @param messageId      消息 ID
 * @param senderId       发送者
 * @param senderNickname 发送者昵称（帧里直接展示，避免监听器查库）
 * @param preview        最后消息摘要（60 字以内，与 t_conversation.last_message_preview 同口径）
 * @param createdAt      发送时间
 * @param unreadCount    发送后接收者的全站私信未读数
 */
public record DirectMessageSentEvent(
        Long receiverId,
        Long conversationId,
        Long messageId,
        Long senderId,
        String senderNickname,
        String preview,
        LocalDateTime createdAt,
        int unreadCount) {
}
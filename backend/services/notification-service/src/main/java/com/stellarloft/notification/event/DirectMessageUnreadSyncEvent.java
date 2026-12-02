package com.stellarloft.notification.event;

/**
 * 私信未读同步事件（单向删除未读消息 / 隐藏会话清零未读后发布）。
 *
 * <p>只推送给操作者本人（多标签页角标同步），严禁推送给对方——单向删除与
 * 隐藏会话对对方完全无感知，这是产品语义红线。
 *
 * @param userId           操作者
 * @param conversationId   会话 ID
 * @param totalUnreadCount 操作后的全站私信未读总数
 */
public record DirectMessageUnreadSyncEvent(
        Long userId,
        Long conversationId,
        int totalUnreadCount) {
}

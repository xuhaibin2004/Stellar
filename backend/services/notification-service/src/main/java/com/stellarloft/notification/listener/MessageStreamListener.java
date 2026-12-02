package com.stellarloft.notification.listener;

import com.stellarloft.notification.event.DirectMessageRecalledEvent;
import com.stellarloft.notification.event.DirectMessageSentEvent;
import com.stellarloft.notification.event.DirectMessageUnreadSyncEvent;
import com.stellarloft.notification.service.NotificationStreamService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 私信 SSE 推送监听器：只推帧，不落库、不查库。
 *
 * <p>私信不写 t_notification（避免和铃铛重复，私信有自己的未读角标）；
 * 推送复用既有通知 SSE 流，新增 event: message 帧——notification 是全站实时出口，
 * message 模块只发布事件，不依赖 notification。
 *
 * <p>三类帧：{@code message}（新消息，推接收者）、{@code message_recalled}
 * （撤回，推接收者 + 发送者多端同步）、{@code message_unread}（单向删除/隐藏会话
 * 的角标同步，<b>仅推操作者本人，严禁推给对方</b>——单向操作对对方完全无感知）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageStreamListener {

    /** SSE 事件名（与前端 handleFrame 的分支对应） */
    public static final String MESSAGE_EVENT = "message";

    /** 撤回帧事件名：接收者与发送者都会收到（发送者多端同步「你撤回了一条消息」） */
    public static final String MESSAGE_RECALLED_EVENT = "message_recalled";

    /** 未读角标同步帧事件名：仅推送给操作者本人 */
    public static final String MESSAGE_UNREAD_EVENT = "message_unread";

    private final NotificationStreamService notificationStreamService;

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMessageSent(DirectMessageSentEvent event) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("conversationId", event.conversationId());
            payload.put("messageId", event.messageId());
            payload.put("senderId", event.senderId());
            payload.put("senderNickname", nicknameOf(event.senderNickname()));
            payload.put("preview", event.preview());
            payload.put("createdAt", event.createdAt());
            payload.put("unreadCount", event.unreadCount());
            notificationStreamService.push(event.receiverId(), MESSAGE_EVENT, payload);
        } catch (Exception e) {
            // 推送失败不影响业务：消息已落库，接收者下次进页面拉未读
            log.warn("私信 SSE 推送失败: receiverId={}, conversationId={}", event.receiverId(), event.conversationId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMessageRecalled(DirectMessageRecalledEvent event) {
        try {
            // 基础帧字段对两端一致，仅 unreadCount 语境不同（各自的全站私信未读数）
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("conversationId", event.conversationId());
            payload.put("messageId", event.messageId());
            payload.put("senderId", event.senderId());
            payload.put("recalledAt", event.recalledAt());
            payload.put("wasLastMessage", event.wasLastMessage());
            payload.put("lastMessagePreview", event.lastMessagePreview());
            payload.put("unreadCount", event.receiverUnreadCount());
            // 接收者帧
            notificationStreamService.push(event.receiverId(), MESSAGE_RECALLED_EVENT, payload);
            // 发送者多端同步帧（unreadCount 换成发送者语境）
            Map<String, Object> senderPayload = new LinkedHashMap<>(payload);
            senderPayload.put("unreadCount", event.senderUnreadCount());
            notificationStreamService.push(event.senderId(), MESSAGE_RECALLED_EVENT, senderPayload);
        } catch (Exception e) {
            // 推送失败不影响业务：撤回已落库，双方下次进页面按 RECALLED 状态渲染
            log.warn("私信撤回 SSE 推送失败: conversationId={}, messageId={}", event.conversationId(), event.messageId(), e);
        }
    }

    @Async("notificationExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onUnreadSync(DirectMessageUnreadSyncEvent event) {
        try {
            // 仅推送给操作者本人（多标签页角标同步）；单向删除/隐藏会话严禁打扰对方
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("conversationId", event.conversationId());
            payload.put("totalUnreadCount", event.totalUnreadCount());
            notificationStreamService.push(event.userId(), MESSAGE_UNREAD_EVENT, payload);
        } catch (Exception e) {
            log.warn("私信未读同步 SSE 推送失败: userId={}, conversationId={}", event.userId(), event.conversationId(), e);
        }
    }

    private static String nicknameOf(String nickname) {
        return nickname == null || nickname.isBlank() ? "用户" : nickname;
    }
}
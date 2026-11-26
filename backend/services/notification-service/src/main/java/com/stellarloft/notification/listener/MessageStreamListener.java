package com.stellarloft.notification.listener;

import com.stellarloft.notification.event.DirectMessageSentEvent;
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
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageStreamListener {

    /** SSE 事件名（与前端 handleFrame 的分支对应） */
    public static final String MESSAGE_EVENT = "message";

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

    private static String nicknameOf(String nickname) {
        return nickname == null || nickname.isBlank() ? "用户" : nickname;
    }
}
package com.stellarloft.notification.converter;

import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.entity.Message;
import com.stellarloft.notification.vo.ConversationItem;
import com.stellarloft.notification.vo.MessageRef;
import com.stellarloft.notification.vo.MessageView;

import java.time.LocalDateTime;

/** Conversation / Message 的 Entity ↔ VO 转换。 */
public final class MessageConverter {

    private MessageConverter() {
    }

    /**
     * 会话列表项：末条摘要/时间/状态/发送者按操作方侧别取「有效值」——
     * 本侧 {@code override_last_message_id == null} 用共享列；{@code == 0} 表示
     * 清屏/删空（空摘要）；{@code > 0} 用本侧覆写列（对方视图不受影响）。
     */
    public static ConversationItem toConversationItem(Conversation conversation,
                                                      UserBrief peer, int unreadCount, Long meId) {
        EffectiveLast last = effectiveLastOf(conversation, meId);
        return new ConversationItem(conversation.getId(), peer, last.preview(), last.at(),
                unreadCount, conversation.getCreatedAt(), last.status(), last.senderId());
    }

    public static MessageView toView(Message message) {
        String status = message.getStatus();
        boolean deleted = Message.STATUS_DELETED.equals(status);
        boolean recalled = Message.STATUS_RECALLED.equals(status);
        // RECALLED 与 DELETED 一律置空原文：任何场景（列表/详情/发送返回值）都不允许泄漏
        return new MessageView(message.getId(), message.getConversationId(), message.getSenderId(),
                message.getReceiverId(), deleted || recalled ? "" : message.getContent(), deleted,
                status, recalled, recalled ? message.getRecalledAt() : null, message.getCreatedAt());
    }

    public static MessageRef toRef(Message message) {
        return new MessageRef(message.getId(), message.getConversationId(), message.getSenderId(),
                message.getReceiverId(), message.getStatus(), message.getContent());
    }

    /** 会话末条在「操作方视图」下的有效值（共享列 / 覆写列 / 空摘要三态） */
    private record EffectiveLast(String preview, LocalDateTime at, String status, Long senderId) {
    }

    private static EffectiveLast effectiveLastOf(Conversation conversation, Long meId) {
        boolean isA = conversation.getUserAId().equals(meId);
        Long overrideId = isA ? conversation.getAOverrideLastMessageId() : conversation.getBOverrideLastMessageId();
        if (overrideId == null) {
            // 未覆写：双方共享口径（含管理员删除/撤回的占位文案与状态）
            return new EffectiveLast(conversation.getLastMessagePreview(), conversation.getLastMessageAt(),
                    conversation.getLastMessageStatus(), conversation.getLastMessageSenderId());
        }
        LocalDateTime overrideAt = isA ? conversation.getAOverrideLastMessageAt()
                : conversation.getBOverrideLastMessageAt();
        String overridePreview = isA ? conversation.getAOverrideLastMessagePreview()
                : conversation.getBOverrideLastMessagePreview();
        if (overrideId == 0L) {
            // 本侧已删空/清屏：空摘要，时间保留覆写时快照用于排序语境
            return new EffectiveLast("", overrideAt, null, null);
        }
        // 本侧覆写到某条可见消息：状态与发送者未落覆写列（预览已按状态脱敏），置 null 不误导前端
        return new EffectiveLast(overridePreview,
                overrideAt != null ? overrideAt : conversation.getLastMessageAt(), null, null);
    }
}

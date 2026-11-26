package com.stellarloft.notification.converter;

import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.entity.Message;
import com.stellarloft.notification.vo.ConversationItem;
import com.stellarloft.notification.vo.MessageRef;
import com.stellarloft.notification.vo.MessageView;

/** Conversation / Message 的 Entity ↔ VO 转换。 */
public final class MessageConverter {

    private MessageConverter() {
    }

    public static ConversationItem toConversationItem(Conversation conversation,
                                                      UserBrief peer, int unreadCount) {
        return new ConversationItem(conversation.getId(), peer, conversation.getLastMessagePreview(),
                conversation.getLastMessageAt(), unreadCount, conversation.getCreatedAt());
    }

    public static MessageView toView(Message message) {
        boolean deleted = Message.STATUS_DELETED.equals(message.getStatus());
        return new MessageView(message.getId(), message.getConversationId(), message.getSenderId(),
                message.getReceiverId(), deleted ? "" : message.getContent(), deleted, message.getCreatedAt());
    }

    public static MessageRef toRef(Message message) {
        return new MessageRef(message.getId(), message.getConversationId(), message.getSenderId(),
                message.getReceiverId(), message.getStatus(), message.getContent());
    }
}

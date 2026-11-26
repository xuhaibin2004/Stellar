package com.stellarloft.notification.converter;

import com.stellarloft.notification.vo.ConversationReadResponse;
import com.stellarloft.notification.vo.ReadResultResponse;
import com.stellarloft.notification.vo.StartConversationResponse;

/** 会话/已读类复合 VO 组装。 */
public final class ConversationConverter {

    private ConversationConverter() {
    }

    public static StartConversationResponse toStartResponse(Long conversationId,
                                                            com.stellarloft.notification.vo.MessageView message) {
        return new StartConversationResponse(conversationId, message);
    }

    public static ConversationReadResponse toReadResponse(int readCount, int unreadCount) {
        return new ConversationReadResponse(readCount, unreadCount);
    }

    public static ReadResultResponse toReadResult(int unreadCount) {
        return new ReadResultResponse(unreadCount);
    }
}

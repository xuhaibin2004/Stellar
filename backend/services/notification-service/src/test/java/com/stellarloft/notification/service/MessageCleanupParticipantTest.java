package com.stellarloft.notification.service;

import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.map.ConversationMapper;
import com.stellarloft.notification.map.MessageMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessageCleanupParticipantTest {

    private final ConversationMapper conversationMapper = mock(ConversationMapper.class);
    private final MessageMapper messageMapper = mock(MessageMapper.class);
    private final MessageCleanupParticipant participant =
            new MessageCleanupParticipant(conversationMapper, messageMapper);

    @Test
    void deletesConversationMessagesAndOrphanFallback() {
        Conversation conversation = new Conversation();
        conversation.setId(5L);
        when(conversationMapper.selectList(any())).thenReturn(List.of(conversation));

        participant.deleteUserData(7L);

        verify(messageMapper, times(2)).delete(any());
        verify(conversationMapper).deleteByIds(List.of(5L));
    }

    @Test
    void orphanFallbackStillRunsWithoutConversations() {
        when(conversationMapper.selectList(any())).thenReturn(List.of());

        participant.deleteUserData(7L);

        verify(messageMapper).delete(any());
    }
}

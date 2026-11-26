package com.stellarloft.notification.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.entity.Message;
import com.stellarloft.notification.map.ConversationMapper;
import com.stellarloft.notification.map.MessageMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/**
 * 注销参与者（order=40）：双向删除私信会话与消息，无孤儿消息。
 */
@Component
@RequiredArgsConstructor
public class MessageCleanupParticipant implements UserDeletionParticipant {

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;

    @Override
    public int order() {
        return 40;
    }

    @Override
    public String name() {
        return "message-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        List<Conversation> conversations = conversationMapper.selectList(
                new LambdaQueryWrapper<Conversation>()
                        .eq(Conversation::getUserAId, userId)
                        .or()
                        .eq(Conversation::getUserBId, userId));
        if (!conversations.isEmpty()) {
            // 与 send / markRead / adminDelete 共用「先会话、后消息」锁序。
            List<Long> ids = conversations.stream()
                    .map(Conversation::getId)
                    .sorted(Comparator.naturalOrder())
                    .toList();
            ids.forEach(conversationMapper::selectByIdForUpdate);
            messageMapper.delete(new LambdaQueryWrapper<Message>()
                    .in(Message::getConversationId, ids));
            conversationMapper.deleteByIds(ids);
        }
        // 兜底清理历史孤儿消息（会话行已缺失但消息仍指向该用户）
        messageMapper.delete(new LambdaQueryWrapper<Message>()
                .eq(Message::getSenderId, userId)
                .or()
                .eq(Message::getReceiverId, userId));
    }
}

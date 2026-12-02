package com.stellarloft.notification.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.notification.client.UserFacade;
import com.stellarloft.notification.domain.service.SensitiveContentGuard;
import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.entity.Message;
import com.stellarloft.notification.map.ConversationMapper;
import com.stellarloft.notification.map.MessageMapper;
import com.stellarloft.notification.service.impl.MessageServiceImpl;
import com.stellarloft.notification.support.MessageRateLimiter;
import com.stellarloft.notification.vo.ConversationReadResponse;
import com.stellarloft.notification.vo.StartConversationResponse;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessageServiceImplConcurrencyTest {

    private ConversationMapper conversationMapper;
    private MessageMapper messageMapper;
    private UserFacade userFacade;
    private MessageServiceImpl service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Message.class);
        conversationMapper = mock(ConversationMapper.class);
        messageMapper = mock(MessageMapper.class);
        userFacade = mock(UserFacade.class);
        BlockFacade blockFacade = mock(BlockFacade.class);
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of());
        SensitiveContentGuard sensitiveContentGuard = mock(SensitiveContentGuard.class);
        MessageRateLimiter rateLimiter = mock(MessageRateLimiter.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new MessageServiceImpl(
                conversationMapper,
                messageMapper,
                userFacade,
                blockFacade,
                sensitiveContentGuard,
                rateLimiter,
                eventPublisher,
                new TransactionTemplate(txManager),
                Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    @Test
    void duplicateConversationUsesLockingReadAfterUniqueKeyRace() {
        when(userFacade.requireActiveUser(5L)).thenReturn(new UserBrief(5L, "a", "A", null, "USER"));
        when(userFacade.requireActiveUser(10L)).thenReturn(new UserBrief(10L, "b", "B", null, "USER"));
        when(conversationMapper.selectOne(any())).thenReturn(null);
        doThrow(new DuplicateKeyException("uk_pair")).when(conversationMapper).insert(any(Conversation.class));
        Conversation raced = new Conversation();
        raced.setId(77L);
        raced.setUserAId(5L);
        raced.setUserBId(10L);
        when(conversationMapper.selectPairForUpdate(5L, 10L)).thenReturn(raced);
        when(conversationMapper.selectByIdForUpdate(77L)).thenReturn(raced);
        doAnswer(invocation -> {
            Message message = invocation.getArgument(0);
            message.setId(1001L);
            return 1;
        }).when(messageMapper).insert(any(Message.class));
        Message saved = new Message();
        saved.setId(1001L);
        saved.setConversationId(77L);
        saved.setSenderId(5L);
        saved.setReceiverId(10L);
        saved.setContent("hello");
        saved.setIsRead(0);
        saved.setStatus(Message.STATUS_NORMAL);
        saved.setCreatedAt(LocalDateTime.now());
        when(messageMapper.selectById(1001L)).thenReturn(saved);
        when(conversationMapper.sumUnread(10L)).thenReturn(1);

        StartConversationResponse response = service.start(5L, 10L, "hello");

        assertThat(response.conversationId()).isEqualTo(77L);
        verify(conversationMapper).selectPairForUpdate(5L, 10L);
        verify(conversationMapper).selectByIdForUpdate(77L);
        verify(conversationMapper).incrementUnread(77L, 10L);
        verify(conversationMapper).updateLastMessageIfNewer(77L, 1001L, saved.getCreatedAt(), "hello",
                5L, Message.STATUS_NORMAL);
    }

    @Test
    void markReadLocksConversationBeforeClearingUnreadCounter() {
        Conversation conversation = new Conversation();
        conversation.setId(77L);
        conversation.setUserAId(5L);
        conversation.setUserBId(10L);
        when(conversationMapper.selectByIdForUpdate(77L)).thenReturn(conversation);
        when(messageMapper.markRead(77L, 10L)).thenReturn(2);
        when(conversationMapper.sumUnread(10L)).thenReturn(0);

        ConversationReadResponse response = service.markRead(10L, 77L);

        assertThat(response.readCount()).isEqualTo(2);
        InOrder order = inOrder(conversationMapper, messageMapper);
        order.verify(conversationMapper).selectByIdForUpdate(77L);
        order.verify(messageMapper).markRead(77L, 10L);
        order.verify(conversationMapper).clearUnread(77L, 10L);
    }

    @Test
    void adminDeleteLocksConversationBeforeMessage() {
        Message message = new Message();
        message.setId(1001L);
        message.setConversationId(77L);
        message.setStatus(Message.STATUS_NORMAL);
        when(messageMapper.selectById(1001L)).thenReturn(message);
        when(messageMapper.selectByIdForUpdate(1001L)).thenReturn(message);
        when(messageMapper.update(any(), any())).thenReturn(1);
        when(conversationMapper.fixPreviewStatusIfLast(77L, 1001L, MessageServiceImpl.DELETED_PLACEHOLDER,
                Message.STATUS_DELETED)).thenReturn(1);

        service.adminDelete(1001L);

        InOrder order = inOrder(conversationMapper, messageMapper);
        order.verify(conversationMapper).selectByIdForUpdate(77L);
        order.verify(messageMapper).selectByIdForUpdate(1001L);
        order.verify(messageMapper).update(any(), any());
    }
}

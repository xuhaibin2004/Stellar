package com.stellarloft.notification.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.notification.client.UserFacade;
import com.stellarloft.notification.domain.service.SensitiveContentGuard;
import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.entity.Message;
import com.stellarloft.notification.event.DirectMessageUnreadSyncEvent;
import com.stellarloft.notification.map.ConversationMapper;
import com.stellarloft.notification.map.MessageMapper;
import com.stellarloft.notification.service.impl.MessageServiceImpl;
import com.stellarloft.notification.support.MessageRateLimiter;
import com.stellarloft.notification.vo.MessageDeleteResponse;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单向删除单条消息：只隐藏操作方自己的视图，绝不伤对方与举报取证。
 *
 * <p>关键断言：status/content 零改动、对方未读与预览零改动、删末条时回写
 * 本侧覆写列、本人未读消息同步标已读并扣减己方计数。
 */
class MessageServiceImplDeleteForUserTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long USER_A = 5L;
    private static final long USER_B = 10L;
    private static final long CONVERSATION_ID = 77L;
    private static final long MESSAGE_ID = 1001L;
    private static final long PREVIOUS_ID = 1000L;

    private final Clock clock = Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE);
    private ConversationMapper conversationMapper;
    private MessageMapper messageMapper;
    private ApplicationEventPublisher eventPublisher;
    private MessageServiceImpl service;
    private Conversation conversation;
    private Message message;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Message.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Conversation.class);
        conversationMapper = mock(ConversationMapper.class);
        messageMapper = mock(MessageMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.requireActiveUser(any()))
                .thenAnswer(inv -> new UserBrief(inv.getArgument(0), "u", "U", null, "USER"));
        BlockFacade blockFacade = mock(BlockFacade.class);
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of());
        eventPublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new MessageServiceImpl(conversationMapper, messageMapper, userFacade, blockFacade,
                mock(SensitiveContentGuard.class), mock(MessageRateLimiter.class),
                eventPublisher, new TransactionTemplate(txManager), clock);

        conversation = conversation();
        message = message(0);
        when(messageMapper.selectById(MESSAGE_ID)).thenReturn(message);
        when(messageMapper.selectByIdForUpdate(MESSAGE_ID)).thenReturn(message);
        when(conversationMapper.selectByIdForUpdate(CONVERSATION_ID)).thenReturn(conversation);
        when(conversationMapper.sumUnread(USER_B)).thenReturn(3);
    }

    @Test
    void receiverDeletesOwnUnreadMessageSyncsUnreadAndRollsBackPreview() {
        // 会话末条就是被删消息 → 需要回退预览到上一条可见消息
        Message previous = message(1);
        previous.setId(PREVIOUS_ID);
        previous.setContent("上一条消息");
        when(messageMapper.selectList(any())).thenReturn(List.of(previous));

        MessageDeleteResponse response = service.deleteForUser(USER_B, MESSAGE_ID);

        assertThat(response.deleted()).isTrue();
        // 本人未读消息被删：会话未读 2-1=1、全站未读以 sumUnread 为准
        assertThat(response.conversationUnreadCount()).isEqualTo(1);
        assertThat(response.totalUnreadCount()).isEqualTo(3);

        InOrder order = inOrder(conversationMapper, messageMapper);
        order.verify(conversationMapper).selectByIdForUpdate(CONVERSATION_ID);
        order.verify(messageMapper).selectByIdForUpdate(MESSAGE_ID);
        order.verify(messageMapper).markDeletedByReceiver(MESSAGE_ID);
        order.verify(messageMapper).markMessageRead(MESSAGE_ID, NOW);
        order.verify(conversationMapper).decrementUnread(CONVERSATION_ID, USER_B, 1);
        // 己方覆写末条回退到上一条可见消息；对方任何列零改动（只调 IF 侧别 SQL）
        order.verify(conversationMapper).updateMyOverrideLastMessage(CONVERSATION_ID, USER_B,
                PREVIOUS_ID, previous.getCreatedAt(), "上一条消息");
        // 单向删除绝不改 status / content
        verify(messageMapper, never()).update(any(), any());

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(captor.capture());
        DirectMessageUnreadSyncEvent event = (DirectMessageUnreadSyncEvent) captor.getValue();
        assertThat(event.userId()).isEqualTo(USER_B);
        assertThat(event.totalUnreadCount()).isEqualTo(3);
    }

    @Test
    void senderDeletesMessageWithoutTouchingReceiverUnread() {
        when(conversationMapper.sumUnread(USER_A)).thenReturn(1);

        MessageDeleteResponse response = service.deleteForUser(USER_A, MESSAGE_ID);

        assertThat(response.conversationUnreadCount()).isEqualTo(0);
        verify(messageMapper).markDeletedBySender(MESSAGE_ID);
        verify(messageMapper, never()).markMessageRead(any(), any());
        verify(conversationMapper, never()).decrementUnread(any(), any(), anyInt());
    }

    @Test
    void deletingLastVisibleMessageWritesEmptyOverrideWhenNothingRemains() {
        when(messageMapper.selectList(any())).thenReturn(List.of());

        MessageDeleteResponse response = service.deleteForUser(USER_B, MESSAGE_ID);

        assertThat(response.deleted()).isTrue();
        // 删空：覆写 0 + 空预览 + 共享末条时间快照（列表展示「暂无可见消息」）
        verify(conversationMapper).updateMyOverrideLastMessage(CONVERSATION_ID, USER_B,
                0L, conversation.getLastMessageAt(), "");
    }

    @Test
    void deletingNonLastMessageDoesNotTouchOverride() {
        conversation.setLastMessageId(2000L);

        service.deleteForUser(USER_B, MESSAGE_ID);

        verify(conversationMapper, never()).updateMyOverrideLastMessage(any(), any(), any(), any(), any());
    }

    @Test
    void effectiveLastUsesMyOverrideFirst() {
        // 我方此前已覆写到更晚的一条（id=3000），删除的 1001 不是我方有效末条 → 不动覆写
        conversation.setAOverrideLastMessageId(3000L);

        service.deleteForUser(USER_A, MESSAGE_ID);

        verify(conversationMapper, never()).updateMyOverrideLastMessage(any(), any(), any(), any(), any());
    }

    @Test
    void alreadyDeletedByMeReturnsNotFoundWithoutLock() {
        message.setDeletedByReceiver(1);

        assertThatThrownBy(() -> service.deleteForUser(USER_B, MESSAGE_ID))
                .isInstanceOf(BizException.class)
                .hasMessage("消息不存在")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verify(conversationMapper, never()).selectByIdForUpdate(CONVERSATION_ID);
        verify(messageMapper, never()).markDeletedByReceiver(any());
    }

    @Test
    void nonParticipantGetsNotFound() {
        assertThatThrownBy(() -> service.deleteForUser(42L, MESSAGE_ID))
                .isInstanceOf(BizException.class)
                .hasMessage("消息不存在");
        verify(messageMapper, never()).markDeletedBySender(any());
        verify(messageMapper, never()).markDeletedByReceiver(any());
    }

    private Conversation conversation() {
        Conversation row = new Conversation();
        row.setId(CONVERSATION_ID);
        row.setUserAId(USER_A);
        row.setUserBId(USER_B);
        row.setLastMessageId(MESSAGE_ID);
        row.setLastMessageAt(NOW.minusMinutes(1));
        row.setLastMessagePreview("末条预览");
        row.setAUnread(0);
        row.setBUnread(2);
        row.setCreatedAt(NOW.minusDays(1));
        return row;
    }

    private Message message(int isRead) {
        Message row = new Message();
        row.setId(MESSAGE_ID);
        row.setConversationId(CONVERSATION_ID);
        row.setSenderId(USER_A);
        row.setReceiverId(USER_B);
        row.setContent("末条内容");
        row.setIsRead(isRead);
        row.setStatus(Message.STATUS_NORMAL);
        row.setCreatedAt(NOW.minusMinutes(1));
        return row;
    }
}

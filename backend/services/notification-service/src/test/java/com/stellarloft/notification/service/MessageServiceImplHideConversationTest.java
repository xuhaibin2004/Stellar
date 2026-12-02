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
import com.stellarloft.notification.vo.ConversationHideResponse;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 隐藏会话：单向生效、未读清零、可选清屏水位（只进不退）与新消息自动浮出。
 */
class MessageServiceImplHideConversationTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long USER_A = 5L;
    private static final long USER_B = 10L;
    private static final long CONVERSATION_ID = 77L;
    private static final long LAST_MESSAGE_ID = 1001L;

    private final Clock clock = Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE);
    private ConversationMapper conversationMapper;
    private MessageMapper messageMapper;
    private ApplicationEventPublisher eventPublisher;
    private MessageServiceImpl service;
    private Conversation conversation;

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
        when(conversationMapper.selectByIdForUpdate(CONVERSATION_ID)).thenReturn(conversation);
        when(messageMapper.markRead(CONVERSATION_ID, USER_A)).thenReturn(1);
        when(conversationMapper.sumUnread(USER_A)).thenReturn(2);
    }

    @Test
    void hideWithClearHistoryAdvancesWatermarkClearsUnreadAndResetsOverride() {
        ConversationHideResponse response = service.hideConversation(USER_A, CONVERSATION_ID, true);

        assertThat(response.hidden()).isTrue();
        assertThat(response.cleared()).isTrue();
        assertThat(response.totalUnreadCount()).isEqualTo(2);

        InOrder order = inOrder(conversationMapper, messageMapper);
        order.verify(conversationMapper).selectByIdForUpdate(CONVERSATION_ID);
        order.verify(conversationMapper).markHidden(CONVERSATION_ID, USER_A);
        // 无论是否清屏都清零未读：先标已读（维持 V8 未读不变量）再清零计数
        order.verify(messageMapper).markRead(CONVERSATION_ID, USER_A);
        order.verify(conversationMapper).clearUnread(CONVERSATION_ID, USER_A);
        order.verify(conversationMapper).advanceClearedWatermark(CONVERSATION_ID, USER_A, LAST_MESSAGE_ID);
        order.verify(conversationMapper).updateMyOverrideLastMessage(CONVERSATION_ID, USER_A,
                0L, conversation.getLastMessageAt(), "");

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(captor.capture());
        DirectMessageUnreadSyncEvent event = (DirectMessageUnreadSyncEvent) captor.getValue();
        assertThat(event.userId()).isEqualTo(USER_A);
        assertThat(event.totalUnreadCount()).isEqualTo(2);
    }

    @Test
    void hideWithoutClearHistoryKeepsWatermarkAndOverrideUntouched() {
        ConversationHideResponse response = service.hideConversation(USER_A, CONVERSATION_ID, false);

        assertThat(response.cleared()).isFalse();
        verify(conversationMapper).markHidden(CONVERSATION_ID, USER_A);
        verify(messageMapper).markRead(CONVERSATION_ID, USER_A);
        verify(conversationMapper).clearUnread(CONVERSATION_ID, USER_A);
        verify(conversationMapper, never()).advanceClearedWatermark(any(), any(), any());
        verify(conversationMapper, never()).updateMyOverrideLastMessage(any(), any(), any(), any(), any());
    }

    @Test
    void watermarkOnlyAdvancesNeverRollsBack() {
        // 既有水位（5000）高于当前末条（1001）：GREATEST 语义保持 5000，绝不回退
        conversation.setAClearedBeforeId(5000L);

        service.hideConversation(USER_A, CONVERSATION_ID, true);

        verify(conversationMapper).advanceClearedWatermark(CONVERSATION_ID, USER_A, 5000L);
    }

    @Test
    void conversationWithoutMessagesAdvancesWatermarkToZero() {
        conversation.setLastMessageId(null);

        service.hideConversation(USER_A, CONVERSATION_ID, true);

        verify(conversationMapper).advanceClearedWatermark(CONVERSATION_ID, USER_A, 0L);
    }

    @Test
    void bSideUserHidesAsBAndUsesBColumns() {
        when(conversationMapper.selectByIdForUpdate(CONVERSATION_ID)).thenReturn(conversation());
        when(messageMapper.markRead(CONVERSATION_ID, USER_B)).thenReturn(1);
        when(conversationMapper.sumUnread(USER_B)).thenReturn(0);

        service.hideConversation(USER_B, CONVERSATION_ID, true);

        verify(conversationMapper).markHidden(CONVERSATION_ID, USER_B);
        verify(conversationMapper).advanceClearedWatermark(CONVERSATION_ID, USER_B, LAST_MESSAGE_ID);
        verify(conversationMapper).updateMyOverrideLastMessage(eq(CONVERSATION_ID), eq(USER_B),
                eq(0L), any(), any());
    }

    @Test
    void nonParticipantGetsNotFoundWithoutTouchingAnything() {
        assertThatThrownBy(() -> service.hideConversation(42L, CONVERSATION_ID, true))
                .isInstanceOf(BizException.class)
                .hasMessage("会话不存在")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verify(conversationMapper, never()).markHidden(any(), any());
        verify(messageMapper, never()).markRead(any(), any());
    }

    private Conversation conversation() {
        Conversation row = new Conversation();
        row.setId(CONVERSATION_ID);
        row.setUserAId(USER_A);
        row.setUserBId(USER_B);
        row.setLastMessageId(LAST_MESSAGE_ID);
        row.setLastMessageAt(NOW.minusMinutes(1));
        row.setLastMessagePreview("末条预览");
        row.setAUnread(0);
        row.setBUnread(0);
        row.setCreatedAt(NOW.minusDays(1));
        return row;
    }
}

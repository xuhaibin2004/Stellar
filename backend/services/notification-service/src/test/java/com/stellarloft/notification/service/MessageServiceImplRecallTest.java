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
import com.stellarloft.notification.event.DirectMessageRecalledEvent;
import com.stellarloft.notification.map.ConversationMapper;
import com.stellarloft.notification.map.MessageMapper;
import com.stellarloft.notification.service.impl.MessageServiceImpl;
import com.stellarloft.notification.support.MessageRateLimiter;
import com.stellarloft.notification.vo.MessageView;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 撤回单条消息：时间窗边界、角色权限、状态机与未读回扣。
 *
 * <p>撤回是双向生效操作，必须先判参与者（404 防存在性泄露）再判发送者（403），
 * 且严格遵循「先锁会话、再锁消息」的统一锁序。
 */
class MessageServiceImplRecallTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long SENDER = 5L;
    private static final long RECEIVER = 10L;
    private static final long CONVERSATION_ID = 77L;
    private static final long MESSAGE_ID = 1001L;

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

        conversation = new Conversation();
        conversation.setId(CONVERSATION_ID);
        conversation.setUserAId(SENDER);
        conversation.setUserBId(RECEIVER);
        conversation.setLastMessageId(MESSAGE_ID);
        message = message(Message.STATUS_NORMAL, 0, NOW.minusSeconds(119));
        when(messageMapper.selectById(MESSAGE_ID)).thenReturn(message);
        when(messageMapper.selectByIdForUpdate(MESSAGE_ID)).thenReturn(message);
        when(conversationMapper.selectByIdForUpdate(CONVERSATION_ID)).thenReturn(conversation);
        when(conversationMapper.sumUnread(SENDER)).thenReturn(0);
        when(conversationMapper.sumUnread(RECEIVER)).thenReturn(0);
        // markRecalled 落库后重读需要看到 RECALLED 态：直接在桩里推进被共享的 message 对象
        doAnswer(inv -> {
            message.setStatus(Message.STATUS_RECALLED);
            message.setRecalledAt(inv.getArgument(1));
            return 1;
        }).when(messageMapper).markRecalled(eq(MESSAGE_ID), any());
    }

    @Test
    void recallWithinWindowMarksRecalledDecrementsUnreadAndPublishesEvent() {
        MessageView view = service.recall(SENDER, MESSAGE_ID);

        assertThat(view.isRecalled()).isTrue();
        assertThat(view.status()).isEqualTo(Message.STATUS_RECALLED);
        assertThat(view.recalledAt()).isEqualTo(NOW);
        // 双向生效：内容对双方置空，原文只留库内
        assertThat(view.content()).isEmpty();

        InOrder order = inOrder(conversationMapper, messageMapper);
        order.verify(conversationMapper).selectByIdForUpdate(CONVERSATION_ID);
        order.verify(messageMapper).selectByIdForUpdate(MESSAGE_ID);
        order.verify(messageMapper).markRecalled(MESSAGE_ID, NOW);
        order.verify(conversationMapper).decrementUnread(CONVERSATION_ID, RECEIVER, 1);
        // 末条占位 + 覆写列占位
        order.verify(conversationMapper).fixPreviewStatusIfLast(CONVERSATION_ID, MESSAGE_ID,
                MessageServiceImpl.RECALLED_PLACEHOLDER, Message.STATUS_RECALLED);
        order.verify(conversationMapper).fixOverridePreviewIfLast(CONVERSATION_ID, MESSAGE_ID,
                MessageServiceImpl.RECALLED_PLACEHOLDER);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue()).isInstanceOf(DirectMessageRecalledEvent.class);
        DirectMessageRecalledEvent event = (DirectMessageRecalledEvent) captor.getValue();
        assertThat(event.receiverId()).isEqualTo(RECEIVER);
        assertThat(event.senderId()).isEqualTo(SENDER);
        assertThat(event.messageId()).isEqualTo(MESSAGE_ID);
        assertThat(event.wasLastMessage()).isTrue();
        assertThat(event.lastMessagePreview()).isEqualTo(MessageServiceImpl.RECALLED_PLACEHOLDER);
    }

    @Test
    void recallAfterWindowIsRejectedWith409() {
        message.setCreatedAt(NOW.minusSeconds(121));

        assertThatThrownBy(() -> service.recall(SENDER, MESSAGE_ID))
                .isInstanceOf(BizException.class)
                .hasMessage("发送超过 2 分钟的消息无法撤回")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(messageMapper, never()).markRecalled(any(), any());
    }

    @Test
    void recallAtExactWindowBoundaryIsStillAllowed() {
        message.setCreatedAt(NOW.minusSeconds(120));

        assertThat(service.recall(SENDER, MESSAGE_ID).isRecalled()).isTrue();
        verify(messageMapper).markRecalled(MESSAGE_ID, NOW);
    }

    @Test
    void receiverCannotRecallOthersMessage() {
        assertThatThrownBy(() -> service.recall(RECEIVER, MESSAGE_ID))
                .isInstanceOf(BizException.class)
                .hasMessage("只能撤回自己发送的消息")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
        // 权限判定在加锁之前完成
        verify(conversationMapper, never()).selectByIdForUpdate(CONVERSATION_ID);
        verify(messageMapper, never()).markRecalled(any(), any());
    }

    @Test
    void nonParticipantGetsNotFoundWithoutTouchingAnything() {
        assertThatThrownBy(() -> service.recall(42L, MESSAGE_ID))
                .isInstanceOf(BizException.class)
                .hasMessage("消息不存在")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        verify(conversationMapper, never()).selectByIdForUpdate(CONVERSATION_ID);
        verify(messageMapper, never()).markRecalled(any(), any());
    }

    @Test
    void alreadyDeletedMessageCannotBeRecalled() {
        message.setStatus(Message.STATUS_DELETED);

        assertThatThrownBy(() -> service.recall(SENDER, MESSAGE_ID))
                .isInstanceOf(BizException.class)
                .hasMessage("该消息已被删除");
        verify(messageMapper, never()).markRecalled(any(), any());
    }

    @Test
    void alreadyRecalledMessageCannotBeRecalledAgain() {
        message.setStatus(Message.STATUS_RECALLED);
        message.setRecalledAt(NOW.minusSeconds(10));

        assertThatThrownBy(() -> service.recall(SENDER, MESSAGE_ID))
                .isInstanceOf(BizException.class)
                .hasMessage("该消息已被撤回");
        verify(messageMapper, never()).markRecalled(any(), any());
    }

    @Test
    void messageDeletedByMeIsInvisibleForRecall() {
        // 发送者本人已单向删该消息：对本人已「不存在」，撤回入口收敛 404
        message.setDeletedBySender(1);

        assertThatThrownBy(() -> service.recall(SENDER, MESSAGE_ID))
                .isInstanceOf(BizException.class)
                .hasMessage("消息不存在");
        verify(messageMapper, never()).markRecalled(any(), any());
    }

    @Test
    void recalledMessageRejectsNewReportButKeepsAdminRef() {
        message.setStatus(Message.STATUS_RECALLED);
        message.setRecalledAt(NOW.minusSeconds(10));

        assertThatThrownBy(() -> service.reportRef(MESSAGE_ID, RECEIVER))
                .isInstanceOf(BizException.class)
                .hasMessage("消息不存在")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.NOT_FOUND));
        // 管理员引用不受影响：已入库的举报工单仍可查证原文
        assertThat(service.adminRef(MESSAGE_ID).excerpt()).isEqualTo(message.getContent());
    }

    @Test
    void reportRefAlsoRejectsMessageDeletedByReporter() {
        message.setDeletedByReceiver(1);

        assertThatThrownBy(() -> service.reportRef(MESSAGE_ID, RECEIVER))
                .isInstanceOf(BizException.class)
                .hasMessage("消息不存在");
    }

    @Test
    void recallOfReadMessageDoesNotTouchUnreadCounters() {
        message.setIsRead(1);

        service.recall(SENDER, MESSAGE_ID);

        verify(messageMapper).markRecalled(MESSAGE_ID, NOW);
        verify(conversationMapper, never()).decrementUnread(any(), any(), anyInt());
    }

    private Message message(String status, int isRead, LocalDateTime createdAt) {
        Message row = new Message();
        row.setId(MESSAGE_ID);
        row.setConversationId(CONVERSATION_ID);
        row.setSenderId(SENDER);
        row.setReceiverId(RECEIVER);
        row.setContent("未读的私密消息");
        row.setIsRead(isRead);
        row.setStatus(status);
        row.setCreatedAt(createdAt);
        return row;
    }
}

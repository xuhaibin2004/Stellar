package com.stellarloft.notification.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.notification.client.UserFacade;
import com.stellarloft.notification.domain.service.SensitiveContentGuard;
import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.entity.Message;
import com.stellarloft.notification.map.ConversationMapper;
import com.stellarloft.notification.map.MessageMapper;
import com.stellarloft.notification.service.impl.MessageServiceImpl;
import com.stellarloft.notification.support.MessageRateLimiter;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 私信发送的屏蔽守卫：一次批量 RPC、双向判定、文案优先级与 fail-closed。
 *
 * <p>合并两次串行 {@code isBlocked} 的动机不只是省一次往返——单点查询走读池，
 * 刚提交的拉黑关系在主从延迟窗口内读不到，会放行本该拦截的私信。
 */
class MessageServiceImplBlockGuardTest {

    private static final long ME = 5L;
    private static final long PEER = 10L;
    private static final long CONVERSATION_ID = 77L;
    private static final long MESSAGE_ID = 1001L;

    private ConversationMapper conversationMapper;
    private MessageMapper messageMapper;
    private BlockFacade blockFacade;
    private UserFacade userFacade;
    private MessageServiceImpl service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Message.class);
        conversationMapper = mock(ConversationMapper.class);
        messageMapper = mock(MessageMapper.class);
        userFacade = mock(UserFacade.class);
        blockFacade = mock(BlockFacade.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new MessageServiceImpl(conversationMapper, messageMapper, userFacade, blockFacade,
                mock(SensitiveContentGuard.class), mock(MessageRateLimiter.class),
                mock(ApplicationEventPublisher.class), new TransactionTemplate(txManager),
                Clock.system(ZoneId.of("Asia/Shanghai")));

        when(userFacade.requireActiveUser(any()))
                .thenAnswer(inv -> new UserBrief(inv.getArgument(0), "u", "U", null, "USER"));
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of());
        when(conversationMapper.selectById(CONVERSATION_ID)).thenReturn(conversation());
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendSubmitsBothDirectionsInASingleBatchRpc() {
        stubSuccessfulSend();

        assertThat(service.send(ME, CONVERSATION_ID, "你好")).isNotNull();

        ArgumentCaptor<Collection<BlockPair>> captor = ArgumentCaptor.forClass(Collection.class);
        // 只发一次：串行两次 isBlocked 会多一次往返，且走读池可能读不到刚提交的拉黑
        verify(blockFacade, times(1)).findBlockedPairs(captor.capture());
        assertThat(captor.getValue()).containsExactlyInAnyOrder(
                new BlockPair(PEER, ME), new BlockPair(ME, PEER));
    }

    @Test
    void peerBlockingMeRejectsSendWithoutWritingAnything() {
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(PEER, ME)));

        assertThatThrownBy(() -> service.send(ME, CONVERSATION_ID, "你好"))
                .isInstanceOf(BizException.class)
                .hasMessage("对方已拒收你的私信")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(messageMapper, never()).insert(any(Message.class));
        // 不进入事务：既不锁会话，也不动未读计数
        verify(conversationMapper, never()).selectByIdForUpdate(CONVERSATION_ID);
        verify(conversationMapper, never()).incrementUnread(any(), any());
    }

    @Test
    void myOwnBlockAlsoRejectsSend() {
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(ME, PEER)));

        assertThatThrownBy(() -> service.send(ME, CONVERSATION_ID, "你好"))
                .isInstanceOf(BizException.class)
                .hasMessage("你已拉黑对方，请先解除");

        verify(messageMapper, never()).insert(any(Message.class));
    }

    @Test
    void peerRejectionWinsWhenBothDirectionsAreBlocked() {
        // 优先级与文案必须与合并前完全一致：先「对方拒收」，再「你已拉黑」
        when(blockFacade.findBlockedPairs(any()))
                .thenReturn(Set.of(new BlockPair(PEER, ME), new BlockPair(ME, PEER)));

        assertThatThrownBy(() -> service.send(ME, CONVERSATION_ID, "你好"))
                .isInstanceOf(BizException.class)
                .hasMessage("对方已拒收你的私信");
    }

    @Test
    void startIsRejectedWithoutCreatingConversationOrMessage() {
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of(new BlockPair(PEER, ME)));

        assertThatThrownBy(() -> service.start(ME, PEER, "你好"))
                .isInstanceOf(BizException.class)
                .hasMessage("对方已拒收你的私信");

        verify(conversationMapper, never()).insert(any(Conversation.class));
        verify(messageMapper, never()).insert(any(Message.class));
    }

    @Test
    void blockRpcFailureIsFailClosed() {
        // identity 不可用时必须让这次发送失败，绝不能当成「没有拉黑」放行
        when(blockFacade.findBlockedPairs(any()))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "身份服务不可用，请稍后重试"));

        assertThatThrownBy(() -> service.send(ME, CONVERSATION_ID, "你好"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.INTERNAL_ERROR));

        verify(messageMapper, never()).insert(any(Message.class));
    }

    // ===== 辅助 =====

    private void stubSuccessfulSend() {
        when(conversationMapper.selectByIdForUpdate(CONVERSATION_ID)).thenReturn(conversation());
        doAnswer(inv -> {
            Message message = inv.getArgument(0);
            message.setId(MESSAGE_ID);
            return 1;
        }).when(messageMapper).insert(any(Message.class));
        Message saved = new Message();
        saved.setId(MESSAGE_ID);
        saved.setConversationId(CONVERSATION_ID);
        saved.setSenderId(ME);
        saved.setReceiverId(PEER);
        saved.setContent("你好");
        saved.setIsRead(0);
        saved.setStatus(Message.STATUS_NORMAL);
        saved.setCreatedAt(LocalDateTime.now());
        when(messageMapper.selectById(MESSAGE_ID)).thenReturn(saved);
        when(conversationMapper.sumUnread(PEER)).thenReturn(1);
    }

    private static Conversation conversation() {
        Conversation conversation = new Conversation();
        conversation.setId(CONVERSATION_ID);
        conversation.setUserAId(ME);
        conversation.setUserBId(PEER);
        return conversation;
    }
}

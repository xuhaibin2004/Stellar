package com.stellarloft.notification.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.common.api.PageResult;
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
import com.stellarloft.notification.vo.ConversationItem;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会话列表的本侧「有效末条」投影：共享列 / 覆写列 / 删空三态，以及隐藏过滤后的手工分页。
 */
class MessageServiceImplConversationListTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long ME = 5L;
    private static final long PEER = 10L;

    private ConversationMapper conversationMapper;
    private UserFacade userFacade;
    private MessageServiceImpl service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Message.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Conversation.class);
        conversationMapper = mock(ConversationMapper.class);
        userFacade = mock(UserFacade.class);
        MessageServiceImpl realService = new MessageServiceImpl(conversationMapper, mock(MessageMapper.class),
                userFacade, mock(BlockFacade.class), mock(SensitiveContentGuard.class),
                mock(MessageRateLimiter.class), mock(ApplicationEventPublisher.class),
                new TransactionTemplate(txManager()), Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
        service = realService;
    }

    private static PlatformTransactionManager txManager() {
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return txManager;
    }

    @Test
    void conversationItemsCarryMySideEffectiveLastMessage() {
        Conversation shared = conversation(201L);
        // 共享口径：末条 NORMAL，发送者是对方
        shared.setLastMessagePreview("共享末条");
        shared.setLastMessageStatus(Message.STATUS_NORMAL);
        shared.setLastMessageSenderId(PEER);

        Conversation override = conversation(202L);
        // 我侧覆写到一条可见消息（如对方撤回后的占位预览）：状态/发送者未落覆写列 → null
        override.setAOverrideLastMessageId(1234L);
        override.setAOverrideLastMessageAt(NOW.minusMinutes(2));
        override.setAOverrideLastMessagePreview(MessageServiceImpl.RECALLED_PLACEHOLDER);

        Conversation emptied = conversation(203L);
        // 我侧已删空/清屏：0 + 空摘要
        emptied.setAOverrideLastMessageId(0L);
        emptied.setAOverrideLastMessageAt(NOW.minusMinutes(3));
        emptied.setAOverrideLastMessagePreview("");

        when(conversationMapper.countVisibleConversations(ME)).thenReturn(3);
        when(conversationMapper.listVisibleConversations(ME, 0, 10))
                .thenReturn(List.of(shared, override, emptied));
        when(userFacade.findBriefs(any())).thenReturn(Map.of(PEER, new UserBrief(PEER, "u", "U", null, "USER")));

        PageResult<ConversationItem> result = service.listConversations(ME, 1, 10);

        assertThat(result.total()).isEqualTo(3);
        assertThat(result.page()).isEqualTo(1);
        assertThat(result.pageSize()).isEqualTo(10);
        ConversationItem sharedItem = result.list().get(0);
        assertThat(sharedItem.lastMessagePreview()).isEqualTo("共享末条");
        assertThat(sharedItem.lastMessageStatus()).isEqualTo(Message.STATUS_NORMAL);
        assertThat(sharedItem.lastMessageSenderId()).isEqualTo(PEER);
        ConversationItem overrideItem = result.list().get(1);
        assertThat(overrideItem.lastMessagePreview()).isEqualTo(MessageServiceImpl.RECALLED_PLACEHOLDER);
        assertThat(overrideItem.lastMessageAt()).isEqualTo(NOW.minusMinutes(2));
        assertThat(overrideItem.lastMessageStatus()).isNull();
        assertThat(overrideItem.lastMessageSenderId()).isNull();
        ConversationItem emptiedItem = result.list().get(2);
        assertThat(emptiedItem.lastMessagePreview()).isEmpty();
        assertThat(emptiedItem.lastMessageStatus()).isNull();
    }

    @Test
    void pageBeyondTotalSkipsListQueryButKeepsAccurateTotal() {
        when(conversationMapper.countVisibleConversations(ME)).thenReturn(1);

        PageResult<ConversationItem> result = service.listConversations(ME, 2, 10);

        assertThat(result.total()).isEqualTo(1);
        assertThat(result.list()).isEmpty();
        verify(conversationMapper, never()).listVisibleConversations(any(), anyInt(), anyInt());
        verify(userFacade, never()).findBriefs(any());
    }

    @Test
    void unknownPeerFallsBackToPlaceholderBrief() {
        when(conversationMapper.countVisibleConversations(ME)).thenReturn(1);
        when(conversationMapper.listVisibleConversations(ME, 0, 10)).thenReturn(List.of(conversation(201L)));
        when(userFacade.findBriefs(any())).thenReturn(Map.of());

        PageResult<ConversationItem> result = service.listConversations(ME, 1, 10);

        assertThat(result.list().get(0).peer().nickname()).isEqualTo("未知用户");
    }

    private Conversation conversation(long id) {
        Conversation row = new Conversation();
        row.setId(id);
        row.setUserAId(ME);
        row.setUserBId(PEER);
        row.setLastMessageId(id);
        row.setLastMessageAt(NOW.minusMinutes(1));
        row.setLastMessagePreview("共享末条");
        row.setAUnread(0);
        row.setBUnread(0);
        row.setCreatedAt(NOW.minusDays(1));
        return row;
    }
}

package com.stellarloft.notification.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.sensitive.MatchMode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.common.sensitive.SensitiveWordRule;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.notification.client.UserFacade;
import com.stellarloft.notification.domain.service.SensitiveContentGuard;
import com.stellarloft.notification.entity.Conversation;
import com.stellarloft.notification.map.ConversationMapper;
import com.stellarloft.notification.map.MessageMapper;
import com.stellarloft.notification.service.impl.MessageServiceImpl;
import com.stellarloft.notification.support.MessageRateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 私信入口的热更新端到端行为：同一个 {@link SensitiveWordMatcher} 实例被
 * {@code SensitiveContentGuard} 持有，动态规则一换，发送结果立刻变化——<b>业务服务层零改动</b>。
 *
 * <p>{@code MessageServiceImpl} 的生产代码一行没改（仍只依赖 {@code SensitiveContentGuard}），
 * 变的只是它注入的那个内核单例。
 *
 * <p><b>哨兵的位置就是断言的位置</b>：守卫在 {@code validateSend} 里排在
 * 「活跃校验 → 禁言校验 → 接收者校验 → 拉黑校验 → 内容归一化（含敏感词）→ 频控」的最后一步之前，
 * 因此让 {@code messageRateLimiter.tryAcquire} 抛 {@code IllegalStateException}：
 * 看到它 = 守卫已放行；看到 {@code BizException(10001)} = 守卫拦下了。
 */
class MessageServiceImplSensitiveWordHotReloadTest {

    private static final long ME = 5L;
    private static final long PEER = 10L;
    private static final long CONVERSATION_ID = 77L;

    private static final String SENTINEL = "reached-rate-limiter";

    private SensitiveWordMatcher matcher;
    private SensitiveContentGuard guard;
    private MessageRateLimiter rateLimiter;
    private MessageServiceImpl service;

    @BeforeEach
    void setUp() {
        matcher = new SensitiveWordMatcher("");
        guard = new SensitiveContentGuard(matcher);

        ConversationMapper conversationMapper = mock(ConversationMapper.class);
        when(conversationMapper.selectById(CONVERSATION_ID)).thenReturn(conversation());

        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.requireActiveUser(any()))
                .thenAnswer(inv -> new UserBrief(inv.getArgument(0), "u", "U", null, "USER"));

        BlockFacade blockFacade = mock(BlockFacade.class);
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of());

        rateLimiter = mock(MessageRateLimiter.class);
        doThrow(new IllegalStateException(SENTINEL)).when(rateLimiter).tryAcquire(anyLong());

        service = new MessageServiceImpl(conversationMapper, mock(MessageMapper.class),
                userFacade, blockFacade, guard, rateLimiter,
                mock(ApplicationEventPublisher.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    @Test
    void emptyLexiconLetsTheMessageThrough() {
        assertThatThrownBy(() -> service.send(ME, CONVERSATION_ID, "这是一条正常的技术讨论"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(SENTINEL);

        verify(rateLimiter).tryAcquire(ME);
    }

    @Test
    void enablingTheWordHotBlocksTheVeryNextMessage() {
        assertThatThrownBy(() -> service.send(ME, CONVERSATION_ID, "这是一条正常的技术讨论"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(matcher.updateDynamicRules(
                List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L)).isTrue();

        assertThatThrownBy(() -> service.send(ME, CONVERSATION_ID, "这里有违禁词"))
                .isInstanceOf(BizException.class)
                .hasMessage(SensitiveContentGuard.REJECT_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));

        // 命中即拒绝：频控都不该被消耗（否则用户会因为发了一句脏话被额外罚一次配额）。
        // 计数 1 而非 0 —— 加词之前那次发送确实走到了频控，恰好证明「同一入口、同一实例，前后行为不同」。
        verify(rateLimiter, times(1)).tryAcquire(anyLong());
    }

    @Test
    void removingTheWordRestoresPassThroughImmediately() {
        matcher.updateDynamicRules(List.of(new SensitiveWordRule("违禁词", MatchMode.CONTAINS)), 1L);

        assertThatThrownBy(() -> service.send(ME, CONVERSATION_ID, "这里有违禁词"))
                .isInstanceOf(BizException.class);

        // 停用 / 删除走的是「全量替换为空集」，而不是增量删除——所以下一轮立刻恢复放行
        assertThat(matcher.updateDynamicRules(List.of(), 2L)).isTrue();
        assertThat(matcher.dynamicWordCount()).isZero();

        assertThatThrownBy(() -> service.send(ME, CONVERSATION_ID, "这里有违禁词"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(SENTINEL);
    }

    private static Conversation conversation() {
        Conversation conversation = new Conversation();
        conversation.setId(CONVERSATION_ID);
        conversation.setUserAId(ME);
        conversation.setUserBId(PEER);
        return conversation;
    }
}

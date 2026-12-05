package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.stellarloft.content.client.UserFacade;import com.stellarloft.content.domain.service.QuestionHotScore;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.Answer;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Question;
import com.stellarloft.content.event.AnswerAcceptedEvent;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import com.stellarloft.content.map.AnswerMapper;
import com.stellarloft.content.map.AnswerVoteMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.AnswerView;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.identity.api.UserBrief;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnswerServiceImplAcceptConcurrencyTest {

    private AnswerMapper answerMapper;
    private QuestionMapper questionMapper;
    private AnswerVoteMapper answerVoteMapper;
    private UserFacade userFacade;
    private QuestionService questionService;
    private BoardService boardService;
    private ApplicationEventPublisher eventPublisher;
    private AnswerServiceImpl service;

    @BeforeEach
    void setUp() {
        // LambdaUpdateWrapper 依赖 MyBatis-Plus 的实体元数据缓存；单类运行时不依赖其他测试的副作用
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), Question.class);
        answerMapper = mock(AnswerMapper.class);
        questionMapper = mock(QuestionMapper.class);
        answerVoteMapper = mock(AnswerVoteMapper.class);
        userFacade = mock(UserFacade.class);
        questionService = mock(QuestionService.class);
        boardService = mock(BoardService.class);
        Board board = new Board();
        board.setId(5L);
        board.setIsActive(1);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(board);
        eventPublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new AnswerServiceImpl(
                answerMapper,
                questionMapper,
                answerVoteMapper,
                questionService,
                boardService,
                userFacade,
                eventPublisher,
                mock(SensitiveContentGuard.class),
                mock(ReviewPolicy.class),
                mock(MentionService.class),
                new TransactionTemplate(txManager),
                mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class),
                mock(ContentBlockGuard.class));
        when(userFacade.findBriefs(any())).thenReturn(Map.of(20L, new UserBrief(20L, "u20", "U20", null, "USER")));
        // accept 的权限 / 可见性校验先于拉黑：问题作者必须是操作者本人（10L）
        when(questionService.requirePublishedRef(100L))
                .thenReturn(new QuestionRef(100L, 10L, "Q Title", false));
    }

    @Test
    void locksQuestionFirstSwitchesAcceptedAndDefersUserSyncAfterCommit() {
        Question q = publishedQuestion(100L, 10L, 201L);
        when(questionMapper.selectById(100L)).thenReturn(q);
        Answer oldAnswer = publishedAnswer(201L, 100L, 21L, 1);
        Answer newAnswer = publishedAnswer(202L, 100L, 20L, 0);

        when(answerMapper.selectById(202L)).thenReturn(newAnswer);
        when(answerMapper.selectById(201L)).thenReturn(oldAnswer);
        when(answerMapper.selectByIdForUpdate(202L)).thenReturn(newAnswer);
        when(answerMapper.selectByIdForUpdate(201L)).thenReturn(oldAnswer);
        // 返回视图前会重新取一次「公开可见」的回答（含作者可见性过滤）
        when(answerMapper.selectVisibleById(202L, null)).thenReturn(newAnswer);
        when(questionMapper.selectByIdForUpdate(100L)).thenReturn(q);

        AnswerView view = service.accept(202L, 10L);
        assertThat(view.id()).isEqualTo(202L);

        // 严格锁序验证：selectByIdForUpdate(questionId) 必须在任何写 t_answer / t_question 之前
        InOrder order = inOrder(boardService, questionMapper, answerMapper);
        order.verify(boardService).requireByIdForUpdate(5L);
        order.verify(questionMapper).selectByIdForUpdate(100L);
        order.verify(answerMapper).setAccepted(201L, 0);
        order.verify(questionMapper).adjustHotScore(100L, -QuestionHotScore.ACCEPT_WEIGHT);
        order.verify(answerMapper).setAccepted(202L, 1);
        order.verify(questionMapper).adjustHotScore(100L, QuestionHotScore.ACCEPT_WEIGHT);
        order.verify(questionMapper).update(any(), any());

        // 事务内绝不直接调远端 RPC
        verify(userFacade, never()).adjustReputation(anyLong(), any(), any(), any());
        verify(userFacade, never()).awardBadge(anyLong(), any());

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(2)).publishEvent(events.capture());
        UserInteractionSyncEvent syncEvent = events.getAllValues().stream()
                .filter(UserInteractionSyncEvent.class::isInstance)
                .map(UserInteractionSyncEvent.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(syncEvent.commands()).containsExactly(
                new UserInteractionSyncEvent.AdjustReputation(21L, ReputationAction.ANSWER_ACCEPT_CANCELED, "ANSWER", 201L),
                // 采纳榜解耦：旧采纳作者 -1、新采纳作者 +1，identity 不再跨库 JOIN t_answer
                new UserInteractionSyncEvent.AdjustAcceptedAnswerCount(21L, -1),
                new UserInteractionSyncEvent.AdjustAcceptedAnswerCount(20L, 1),
                new UserInteractionSyncEvent.AdjustReputation(20L, ReputationAction.ANSWER_ACCEPTED, "ANSWER", 202L),
                new UserInteractionSyncEvent.AwardBadge(20L, AnswerServiceImpl.BADGE_FIRST_ACCEPTED));
        assertThat(events.getAllValues()).anyMatch(AnswerAcceptedEvent.class::isInstance);
    }

    @Test
    void returnsIdempotentlyUnderLockWhenAlreadyAcceptedAndRetriesTransientDeadlock() {
        Question q = publishedQuestion(100L, 10L, 202L);
        when(questionMapper.selectById(100L)).thenReturn(q);
        Answer accepted = publishedAnswer(202L, 100L, 20L, 1);
        when(answerMapper.selectById(202L)).thenReturn(accepted);
        when(answerMapper.selectByIdForUpdate(202L)).thenReturn(accepted);
        when(answerMapper.selectVisibleById(202L, null)).thenReturn(accepted);

        AtomicInteger attempts = new AtomicInteger();
        when(questionMapper.selectByIdForUpdate(100L)).thenAnswer(inv -> {
            if (attempts.incrementAndGet() == 1) {
                throw new CannotAcquireLockException("Deadlock found when trying to get lock");
            }
            return q;
        });

        AnswerView view = service.accept(202L, 10L);
        assertThat(view.isAccepted()).isTrue();
        assertThat(attempts.get()).isEqualTo(2);
        verify(answerMapper, never()).setAccepted(anyLong(), anyInt());
        verify(questionMapper, never()).adjustHotScore(anyLong(), anyInt());
        verify(eventPublisher, never()).publishEvent(any());
    }

    private static Question publishedQuestion(Long id, Long authorId, Long acceptedAnswerId) {
        Question q = new Question();
        q.setId(id);
        q.setAuthorId(authorId);
        q.setBoardId(5L);
        q.setTitle("Q Title");
        q.setStatus(Question.STATUS_PUBLISHED);
        q.setAcceptedAnswerId(acceptedAnswerId);
        return q;
    }

    private static Answer publishedAnswer(Long id, Long questionId, Long authorId, int accepted) {
        Answer a = new Answer();
        a.setId(id);
        a.setQuestionId(questionId);
        a.setAuthorId(authorId);
        a.setStatus(Answer.STATUS_PUBLISHED);
        a.setIsAccepted(accepted);
        a.setContentMd("content");
        return a;
    }
}

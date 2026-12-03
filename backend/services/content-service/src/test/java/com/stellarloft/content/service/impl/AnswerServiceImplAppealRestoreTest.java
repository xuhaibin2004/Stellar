package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.Answer;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Question;
import com.stellarloft.content.map.AnswerMapper;
import com.stellarloft.content.map.AnswerVoteMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.AppealRestoreOutcome;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code AnswerServiceImpl#approveRejectedFromAppeal} 的单元测试：覆盖申诉系统 Phase 2 的
 * REJECTED -> PUBLISHED 恢复发布能力（幂等、锁序、计数口径，且不重复发 QUESTION_ANSWERED 声望）。
 */
class AnswerServiceImplAppealRestoreTest {

    private static final long ANSWER_ID = 1L;
    private static final long QUESTION_ID = 2L;
    private static final long ANSWER_AUTHOR = 10L;
    private static final long QUESTION_AUTHOR = 20L;
    private static final long BOARD_ID = 5L;

    private AnswerMapper answerMapper;
    private QuestionMapper questionMapper;
    private BoardService boardService;
    private MentionService mentionService;
    private ApplicationEventPublisher eventPublisher;
    private AnswerServiceImpl service;

    @BeforeEach
    void setUp() {
        // 纯 Mockito 装配没有 MyBatis-Plus 容器：LambdaUpdateWrapper 需要先注册实体的 TableInfo 缓存
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Answer.class);
        answerMapper = mock(AnswerMapper.class);
        questionMapper = mock(QuestionMapper.class);
        boardService = mock(BoardService.class);
        mentionService = mock(MentionService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        Board board = Board.create("b", "B", "d", 0);
        board.setId(BOARD_ID);
        when(boardService.requireByIdForUpdate(BOARD_ID)).thenReturn(board);
        when(questionMapper.selectById(QUESTION_ID)).thenReturn(question());
        when(questionMapper.selectByIdForUpdate(QUESTION_ID)).thenReturn(question());
        when(answerMapper.update(any(), any())).thenReturn(1);

        UserFacade userFacade = mock(UserFacade.class);
        service = new AnswerServiceImpl(
                answerMapper,
                questionMapper,
                mock(AnswerVoteMapper.class),
                mock(QuestionService.class),
                boardService,
                userFacade,
                eventPublisher,
                mock(SensitiveContentGuard.class),
                mock(ReviewPolicy.class),
                mentionService,
                new TransactionTemplate(txManager),
                mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class),
                new ContentBlockGuard(userFacade));
    }

    private static Question question() {
        Question question = new Question();
        question.setId(QUESTION_ID);
        question.setAuthorId(QUESTION_AUTHOR);
        question.setBoardId(BOARD_ID);
        question.setTitle("标题");
        question.setStatus(Question.STATUS_PUBLISHED);
        return question;
    }

    private static Answer answer(String status) {
        Answer answer = new Answer();
        answer.setId(ANSWER_ID);
        answer.setQuestionId(QUESTION_ID);
        answer.setAuthorId(ANSWER_AUTHOR);
        answer.setStatus(status);
        return answer;
    }

    @Test
    void rejectedAnswerIsRestoredToPublishedAndCountsIncrementedOnceWithoutReputation() {
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(answer(Answer.STATUS_REJECTED));
        when(answerMapper.selectByIdForUpdate(ANSWER_ID)).thenReturn(answer(Answer.STATUS_REJECTED));

        AppealRestoreOutcome outcome = service.approveRejectedFromAppeal(ANSWER_ID);

        assertThat(outcome).isEqualTo(AppealRestoreOutcome.RESTORED);
        verify(answerMapper).update(any(), any());
        verify(questionMapper).adjustAnswerCount(QUESTION_ID, 1);
        // 只发一次计数事件（AdjustAnswerCount），绝不额外发 QUESTION_ANSWERED 声望——
        // 避免「审核通过 + 申诉通过」两次加分
        verify(eventPublisher, times(1)).publishEvent(any(Object.class));
        verify(mentionService).onAnswerPublished(eq(QUESTION_ID), eq(ANSWER_ID), eq(ANSWER_AUTHOR),
                any(), any(), eq(QUESTION_AUTHOR));
    }

    @Test
    void alreadyPublishedAnswerIsIdempotentAndNeverDoubleCounts() {
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(answer(Answer.STATUS_PUBLISHED));
        when(answerMapper.selectByIdForUpdate(ANSWER_ID)).thenReturn(answer(Answer.STATUS_PUBLISHED));

        AppealRestoreOutcome outcome = service.approveRejectedFromAppeal(ANSWER_ID);

        assertThat(outcome).isEqualTo(AppealRestoreOutcome.ALREADY_RESTORED);
        verify(answerMapper, never()).update(any(), any());
        verify(questionMapper, never()).adjustAnswerCount(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyInt());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
        verify(mentionService, never()).onAnswerPublished(any(), any(), any(), any(), any(), any());
    }

    @Test
    void pendingAnswerThrowsStateNotAllowed() {
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(answer(Answer.STATUS_PENDING));
        when(answerMapper.selectByIdForUpdate(ANSWER_ID)).thenReturn(answer(Answer.STATUS_PENDING));

        assertThatThrownBy(() -> service.approveRejectedFromAppeal(ANSWER_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(answerMapper, never()).update(any(), any());
    }

    @Test
    void hiddenAnswerThrowsStateNotAllowed() {
        when(answerMapper.selectById(ANSWER_ID)).thenReturn(answer(Answer.STATUS_HIDDEN));
        when(answerMapper.selectByIdForUpdate(ANSWER_ID)).thenReturn(answer(Answer.STATUS_HIDDEN));

        assertThatThrownBy(() -> service.approveRejectedFromAppeal(ANSWER_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(answerMapper, never()).update(any(), any());
    }
}

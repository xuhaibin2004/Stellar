package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Question;
import com.stellarloft.content.map.AnswerMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.map.QuestionTagMapper;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.QuestionViewService;
import com.stellarloft.content.service.TagFollowService;
import com.stellarloft.content.service.TagService;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code QuestionServiceImpl#approveRejectedFromAppeal} 的单元测试：覆盖申诉系统 Phase 2 的
 * REJECTED -> PUBLISHED 恢复发布能力（幂等、锁序、计数口径）。
 */
class QuestionServiceImplAppealRestoreTest {

    private static final long QUESTION_ID = 1L;
    private static final long AUTHOR_ID = 10L;
    private static final long BOARD_ID = 5L;

    private QuestionMapper questionMapper;
    private BoardService boardService;
    private MentionService mentionService;
    private ApplicationEventPublisher eventPublisher;
    private QuestionServiceImpl service;

    @BeforeEach
    void setUp() {
        // 纯 Mockito 装配没有 MyBatis-Plus 容器：LambdaUpdateWrapper 需要先注册实体的 TableInfo 缓存
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Question.class);
        questionMapper = mock(QuestionMapper.class);
        boardService = mock(BoardService.class);
        mentionService = mock(MentionService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        Board board = Board.create("b", "B", "d", 0);
        board.setId(BOARD_ID);
        when(boardService.requireByIdForUpdate(BOARD_ID)).thenReturn(board);
        when(questionMapper.update(any(), any())).thenReturn(1);

        service = new QuestionServiceImpl(
                questionMapper,
                mock(QuestionTagMapper.class),
                mock(AnswerMapper.class),
                boardService,
                mock(TagService.class),
                mock(TagFollowService.class),
                mock(UserFacade.class),
                mock(QuestionViewService.class),
                mock(SensitiveContentGuard.class),
                mock(ReviewPolicy.class),
                mentionService,
                eventPublisher,
                new TransactionTemplate(txManager),
                mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class));
    }

    private static Question question(String status) {
        Question question = new Question();
        question.setId(QUESTION_ID);
        question.setAuthorId(AUTHOR_ID);
        question.setBoardId(BOARD_ID);
        question.setTitle("标题");
        question.setStatus(status);
        return question;
    }

    @Test
    void rejectedQuestionIsRestoredToPublishedAndCountsIncrementedOnce() {
        when(questionMapper.selectById(QUESTION_ID)).thenReturn(question(Question.STATUS_REJECTED));
        when(questionMapper.selectByIdForUpdate(QUESTION_ID)).thenReturn(question(Question.STATUS_REJECTED));

        AppealRestoreOutcome outcome = service.approveRejectedFromAppeal(QUESTION_ID);

        assertThat(outcome).isEqualTo(AppealRestoreOutcome.RESTORED);
        verify(questionMapper).update(any(), any());
        verify(boardService).adjustQuestionCount(BOARD_ID, 1);
        verify(eventPublisher, times(1)).publishEvent(any(Object.class));
        verify(mentionService).onQuestionPublished(eq(QUESTION_ID), eq(AUTHOR_ID), any(), any());
    }

    @Test
    void alreadyPublishedQuestionIsIdempotentAndNeverDoubleCounts() {
        when(questionMapper.selectById(QUESTION_ID)).thenReturn(question(Question.STATUS_PUBLISHED));
        when(questionMapper.selectByIdForUpdate(QUESTION_ID)).thenReturn(question(Question.STATUS_PUBLISHED));

        AppealRestoreOutcome outcome = service.approveRejectedFromAppeal(QUESTION_ID);

        assertThat(outcome).isEqualTo(AppealRestoreOutcome.ALREADY_RESTORED);
        verify(questionMapper, never()).update(any(), any());
        verify(boardService, never()).adjustQuestionCount(anyLong(), anyInt());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
        verify(mentionService, never()).onQuestionPublished(any(), any(), any(), any());
    }

    @Test
    void pendingQuestionThrowsStateNotAllowed() {
        when(questionMapper.selectById(QUESTION_ID)).thenReturn(question(Question.STATUS_PENDING));
        when(questionMapper.selectByIdForUpdate(QUESTION_ID)).thenReturn(question(Question.STATUS_PENDING));

        assertThatThrownBy(() -> service.approveRejectedFromAppeal(QUESTION_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(questionMapper, never()).update(any(), any());
    }

    @Test
    void hiddenQuestionThrowsStateNotAllowed() {
        when(questionMapper.selectById(QUESTION_ID)).thenReturn(question(Question.STATUS_HIDDEN));
        when(questionMapper.selectByIdForUpdate(QUESTION_ID)).thenReturn(question(Question.STATUS_HIDDEN));

        assertThatThrownBy(() -> service.approveRejectedFromAppeal(QUESTION_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(questionMapper, never()).update(any(), any());
    }
}

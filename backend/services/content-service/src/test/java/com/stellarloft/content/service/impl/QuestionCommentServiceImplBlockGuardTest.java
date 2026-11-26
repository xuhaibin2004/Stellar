package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.QuestionCommentCreateRequest;
import com.stellarloft.content.entity.QuestionComment;
import com.stellarloft.content.map.QuestionCommentMapper;
import com.stellarloft.content.map.QuestionCommentVoteMapper;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.CommentRateLimiter;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.UserBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 问题评论 / 回复创建入口的拉黑拦截。
 *
 * <p>真实 {@link ContentBlockGuard} + mock {@link UserFacade}，同时验证拦截位置
 * （先于配额与限流）与「跨问题父评论 404 先于拉黑」的探测防护。
 */
class QuestionCommentServiceImplBlockGuardTest {

    private static final long QUESTION_ID = 1L;
    private static final long AUTHOR = 10L;
    private static final long QUESTION_AUTHOR = 20L;
    private static final long PARENT_AUTHOR = 30L;

    private QuestionCommentMapper commentMapper;
    private UserFacade userFacade;
    private CommentRateLimiter rateLimiter;
    private ContentQuotaService quotaService;
    private QuestionCommentServiceImpl service;

    @BeforeEach
    void setUp() {
        commentMapper = mock(QuestionCommentMapper.class);
        QuestionService questionService = mock(QuestionService.class);
        userFacade = mock(UserFacade.class);
        rateLimiter = mock(CommentRateLimiter.class);
        quotaService = mock(ContentQuotaService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new QuestionCommentServiceImpl(commentMapper, questionService, userFacade, rateLimiter,
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(QuestionCommentVoteMapper.class),
                new TransactionTemplate(txManager), quotaService,
                mock(ContentCascadeDeleteService.class), new ContentBlockGuard(userFacade));

        when(questionService.requireAnswerableRef(QUESTION_ID))
                .thenReturn(new QuestionRef(QUESTION_ID, QUESTION_AUTHOR, "标题", false));
        when(userFacade.requireActiveUser(AUTHOR))
                .thenReturn(new UserBrief(AUTHOR, "actor", "Actor", null, "USER"));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of());
    }

    @Test
    void topLevelCommentIsRejectedBeforeQuotaAndRateLimit() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(QUESTION_AUTHOR, AUTHOR)));

        assertThatThrownBy(() -> service.create(QUESTION_ID, AUTHOR, new QuestionCommentCreateRequest("hi", null)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(quotaService, never()).reserve(anyLong(), any(), any());
        verify(rateLimiter, never()).tryAcquire(anyLong());
        verify(commentMapper, never()).insert(any(QuestionComment.class));
    }

    @Test
    void replyAlsoChecksParentCommentAuthor() {
        when(commentMapper.selectById(500L)).thenReturn(parent(500L, QUESTION_ID, PARENT_AUTHOR));
        // 提问者干净，只有被回复的评论作者拉黑了操作者
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(PARENT_AUTHOR, AUTHOR)));

        assertThatThrownBy(() -> service.create(QUESTION_ID, AUTHOR, new QuestionCommentCreateRequest("hi", 500L)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE);

        verify(commentMapper, never()).insert(any(QuestionComment.class));
    }

    @Test
    void crossQuestionParentIsRejectedAsNotFoundBeforeBlockCheck() {
        // 跨问题回复必须先按 20004 处理，不能因为拉黑提前暴露其他问题的评论存在性
        when(commentMapper.selectById(600L)).thenReturn(parent(600L, 999L, PARENT_AUTHOR));

        assertThatThrownBy(() -> service.create(QUESTION_ID, AUTHOR, new QuestionCommentCreateRequest("hi", 600L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(userFacade, never()).checkBlockedPairs(any());
        verify(commentMapper, never()).insert(any(QuestionComment.class));
    }

    private static QuestionComment parent(Long id, Long questionId, Long authorId) {
        QuestionComment parent = new QuestionComment();
        parent.setId(id);
        parent.setQuestionId(questionId);
        parent.setAuthorId(authorId);
        return parent;
    }
}

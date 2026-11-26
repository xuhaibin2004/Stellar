package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.AnswerCommentCreateRequest;
import com.stellarloft.content.entity.AnswerComment;
import com.stellarloft.content.map.AnswerCommentMapper;
import com.stellarloft.content.map.AnswerCommentVoteMapper;
import com.stellarloft.content.service.AnswerService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.CommentRateLimiter;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.AnswerRef;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 回答评论 / 回复创建入口的拉黑拦截。
 *
 * <p>重点覆盖两件事：拦截先于配额与限流；以及「提问者的拉黑关系不连坐第三方回答下的讨论」——
 * 回答评论只校验回答作者与被回复者，刻意不把 {@code question.authorId} 纳入目标。
 */
class AnswerCommentServiceImplBlockGuardTest {

    private static final long ANSWER_ID = 100L;
    private static final long QUESTION_ID = 200L;
    private static final long AUTHOR = 10L;
    private static final long ANSWER_AUTHOR = 20L;
    private static final long QUESTION_AUTHOR = 30L;
    private static final long PARENT_AUTHOR = 40L;

    private AnswerCommentMapper commentMapper;
    private UserFacade userFacade;
    private CommentRateLimiter rateLimiter;
    private ContentQuotaService quotaService;
    private AnswerCommentServiceImpl service;

    @BeforeEach
    void setUp() {
        commentMapper = mock(AnswerCommentMapper.class);
        AnswerService answerService = mock(AnswerService.class);
        QuestionService questionService = mock(QuestionService.class);
        userFacade = mock(UserFacade.class);
        rateLimiter = mock(CommentRateLimiter.class);
        quotaService = mock(ContentQuotaService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new AnswerCommentServiceImpl(commentMapper, answerService, questionService, userFacade,
                rateLimiter, mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(AnswerCommentVoteMapper.class),
                new TransactionTemplate(txManager), quotaService,
                mock(ContentCascadeDeleteService.class), new ContentBlockGuard(userFacade));

        when(answerService.publishedRef(ANSWER_ID))
                .thenReturn(new AnswerRef(ANSWER_ID, QUESTION_ID, ANSWER_AUTHOR, "摘要", "PUBLISHED"));
        when(questionService.requireAnswerableRef(QUESTION_ID))
                .thenReturn(new QuestionRef(QUESTION_ID, QUESTION_AUTHOR, "标题", false));
        when(userFacade.requireActiveUser(AUTHOR))
                .thenReturn(new UserBrief(AUTHOR, "actor", "Actor", null, "USER"));
        when(userFacade.levelOf(AUTHOR)).thenReturn(ReputationLevel.of(0));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of());
    }

    @Test
    void topLevelCommentIsRejectedBeforeQuotaAndRateLimit() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(ANSWER_AUTHOR, AUTHOR)));

        assertThatThrownBy(() -> service.create(ANSWER_ID, AUTHOR, new AnswerCommentCreateRequest("hi", null)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(quotaService, never()).reserve(anyLong(), any(), any());
        verify(rateLimiter, never()).tryAcquire(anyLong());
        verify(commentMapper, never()).insert(any(AnswerComment.class));
    }

    @Test
    void replyAlsoChecksParentCommentAuthor() {
        when(commentMapper.selectById(500L)).thenReturn(parent(500L, ANSWER_ID, PARENT_AUTHOR));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(PARENT_AUTHOR, AUTHOR)));

        assertThatThrownBy(() -> service.create(ANSWER_ID, AUTHOR, new AnswerCommentCreateRequest("hi", 500L)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE);

        verify(commentMapper, never()).insert(any(AnswerComment.class));
    }

    @Test
    void crossAnswerParentIsRejectedAsNotFoundBeforeBlockCheck() {
        when(commentMapper.selectById(600L)).thenReturn(parent(600L, 999L, PARENT_AUTHOR));

        assertThatThrownBy(() -> service.create(ANSWER_ID, AUTHOR, new AnswerCommentCreateRequest("hi", 600L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(userFacade, never()).checkBlockedPairs(any());
        verify(commentMapper, never()).insert(any(AnswerComment.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void questionAuthorBlockRelationNeverAffectsThirdPartyAnswerDiscussion() {
        // 提问者与评论者互黑，但这条回答是第三方写的：讨论必须照常进行。
        // 守卫只提交「回答作者 × 操作者」两个方向，返回集合里多出来的提问者 Pair 会被忽略。
        when(userFacade.checkBlockedPairs(any()))
                .thenReturn(Set.of(new BlockPair(QUESTION_AUTHOR, AUTHOR)));
        doAnswer(inv -> {
            AnswerComment row = inv.getArgument(0);
            row.setId(900L);
            return 1;
        }).when(commentMapper).insert(any(AnswerComment.class));
        AnswerComment saved = new AnswerComment();
        saved.setId(900L);
        saved.setAnswerId(ANSWER_ID);
        saved.setAuthorId(AUTHOR);
        saved.setContent("hi");
        when(commentMapper.selectById(900L)).thenReturn(saved);

        assertThat(service.create(ANSWER_ID, AUTHOR, new AnswerCommentCreateRequest("hi", null))).isNotNull();

        ArgumentCaptor<Collection<BlockPair>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(userFacade).checkBlockedPairs(captor.capture());
        assertThat(captor.getValue()).containsExactlyInAnyOrder(
                new BlockPair(ANSWER_AUTHOR, AUTHOR), new BlockPair(AUTHOR, ANSWER_AUTHOR));
        assertThat(captor.getValue())
                .noneMatch(pair -> pair.blockerId().equals(QUESTION_AUTHOR) || pair.blockedId().equals(QUESTION_AUTHOR));
        verify(commentMapper).insert(any(AnswerComment.class));
    }

    private static AnswerComment parent(Long id, Long answerId, Long authorId) {
        AnswerComment parent = new AnswerComment();
        parent.setId(id);
        parent.setAnswerId(answerId);
        parent.setAuthorId(authorId);
        return parent;
    }
}

package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.map.QuestionCommentMapper;
import com.stellarloft.content.map.QuestionCommentVoteMapper;
import com.stellarloft.content.service.QuestionCommentService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.QuestionCommentRef;
import com.stellarloft.content.vo.QuestionRef;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.UserBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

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
 * 问题评论投票的拉黑拦截：赞 / 踩拦，撤票放行。
 */
class QuestionCommentVoteServiceImplBlockGuardTest {

    private static final long COMMENT_ID = 100L;
    private static final long QUESTION_ID = 200L;
    private static final long VOTER = 7L;
    private static final long COMMENT_AUTHOR = 8L;

    private QuestionCommentVoteMapper voteMapper;
    private QuestionCommentMapper commentMapper;
    private QuestionCommentService commentService;
    private UserFacade userFacade;
    private QuestionCommentVoteServiceImpl service;

    @BeforeEach
    void setUp() {
        voteMapper = mock(QuestionCommentVoteMapper.class);
        commentMapper = mock(QuestionCommentMapper.class);
        commentService = mock(QuestionCommentService.class);
        QuestionService questionService = mock(QuestionService.class);
        userFacade = mock(UserFacade.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new QuestionCommentVoteServiceImpl(voteMapper, commentMapper, commentService, questionService,
                userFacade, mock(ApplicationEventPublisher.class), txManager, new ContentBlockGuard(userFacade));

        when(userFacade.requireActiveUser(VOTER))
                .thenReturn(new UserBrief(VOTER, "voter", "Voter", null, "USER"));
        when(commentService.voteRef(COMMENT_ID))
                .thenReturn(new QuestionCommentRef(COMMENT_ID, QUESTION_ID, COMMENT_AUTHOR, "摘要"));
        when(questionService.requirePublishedRef(QUESTION_ID))
                .thenReturn(new QuestionRef(QUESTION_ID, 9L, "标题", false));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of());
    }

    @Test
    void upvoteIsRejectedWhenCommentAuthorBlockedTheVoter() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(COMMENT_AUTHOR, VOTER)));

        assertThatThrownBy(() -> service.upvote(COMMENT_ID, VOTER))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(voteMapper, never()).switchToUpvote(anyLong(), anyLong());
        verify(voteMapper, never()).insertUpvoteIfAbsent(anyLong(), anyLong(), anyLong());
    }

    @Test
    void downvoteIsRejectedWhenTheVoterBlockedTheCommentAuthor() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(VOTER, COMMENT_AUTHOR)));

        assertThatThrownBy(() -> service.downvote(COMMENT_ID, VOTER))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.ACTOR_BLOCKED_MESSAGE);

        verify(voteMapper, never()).switchToDownvote(anyLong(), anyLong());
        verify(commentMapper, never()).adjustVoteCount(anyLong(), any(Integer.class), any(Integer.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"cancelUpvote", "cancelDownvote"})
    void retractIsNeverBlocked(String action) {
        when(userFacade.checkBlockedPairs(any()))
                .thenReturn(Set.of(new BlockPair(COMMENT_AUTHOR, VOTER), new BlockPair(VOTER, COMMENT_AUTHOR)));

        if ("cancelUpvote".equals(action)) {
            assertThat(service.cancelUpvote(COMMENT_ID, VOTER)).isNotNull();
            verify(voteMapper).deleteUpvote(COMMENT_ID, VOTER);
        } else {
            assertThat(service.cancelDownvote(COMMENT_ID, VOTER)).isNotNull();
            verify(voteMapper).deleteDownvote(COMMENT_ID, VOTER);
        }

        verify(userFacade, never()).checkBlockedPairs(any());
    }

    @Test
    void selfVoteIsRejectedBeforeTheBlockQuery() {
        when(commentService.voteRef(COMMENT_ID))
                .thenReturn(new QuestionCommentRef(COMMENT_ID, QUESTION_ID, VOTER, "摘要"));

        assertThatThrownBy(() -> service.upvote(COMMENT_ID, VOTER))
                .isInstanceOf(BizException.class)
                .hasMessage("不能给自己的评论投票");

        verify(userFacade, never()).checkBlockedPairs(any());
    }
}

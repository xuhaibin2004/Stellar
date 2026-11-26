package com.stellarloft.content.service.answer.command;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.vo.VoteDirection;
import com.stellarloft.content.domain.vo.VoteTally;
import com.stellarloft.content.gateway.AnswerCommentVoteGateway;
import com.stellarloft.content.service.AnswerCommentService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.AnswerCommentRef;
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

import java.util.Optional;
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
 * 回答评论投票的拉黑拦截：赞 / 踩（含反向切换）拦，撤票放行。
 */
class AnswerCommentVoteCmdExeBlockGuardTest {

    private static final long COMMENT_ID = 100L;
    private static final long ANSWER_ID = 200L;
    private static final long QUESTION_ID = 300L;
    private static final long VOTER = 7L;
    private static final long COMMENT_AUTHOR = 8L;

    private AnswerCommentVoteGateway gateway;
    private AnswerCommentService commentService;
    private UserFacade userFacade;
    private AnswerCommentVoteCmdExe service;

    @BeforeEach
    void setUp() {
        gateway = mock(AnswerCommentVoteGateway.class);
        commentService = mock(AnswerCommentService.class);
        QuestionService questionService = mock(QuestionService.class);
        userFacade = mock(UserFacade.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new AnswerCommentVoteCmdExe(gateway, commentService, questionService, userFacade,
                mock(ApplicationEventPublisher.class), txManager, new ContentBlockGuard(userFacade));

        when(userFacade.requireActiveUser(VOTER))
                .thenReturn(new UserBrief(VOTER, "voter", "Voter", null, "USER"));
        when(commentService.voteRef(COMMENT_ID))
                .thenReturn(new AnswerCommentRef(COMMENT_ID, ANSWER_ID, QUESTION_ID, COMMENT_AUTHOR, "摘要"));
        when(questionService.requirePublishedRef(QUESTION_ID))
                .thenReturn(new QuestionRef(QUESTION_ID, 9L, "标题", false));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of());
    }

    @Test
    void upvoteIsRejectedWhenCommentAuthorBlockedTheVoter() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(COMMENT_AUTHOR, VOTER)));

        assertThatThrownBy(() -> service.execute(AnswerCommentVoteCmd.upvote(COMMENT_ID, VOTER)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(gateway, never()).cast(anyLong(), anyLong(), any());
        verify(gateway, never()).retract(anyLong(), anyLong(), any());
    }

    @Test
    void downvoteAndDirectionSwitchAreRejectedToo() {
        // 点踩与反向切换同样必须拦：否则拉黑后仍能持续拉低对方评论的排序
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(VOTER, COMMENT_AUTHOR)));

        assertThatThrownBy(() -> service.execute(AnswerCommentVoteCmd.downvote(COMMENT_ID, VOTER)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.ACTOR_BLOCKED_MESSAGE);

        verify(gateway, never()).cast(anyLong(), anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"cancelUpvote", "cancelDownvote"})
    void retractIsNeverBlocked(String action) {
        when(userFacade.checkBlockedPairs(any()))
                .thenReturn(Set.of(new BlockPair(COMMENT_AUTHOR, VOTER), new BlockPair(VOTER, COMMENT_AUTHOR)));
        when(gateway.retract(anyLong(), anyLong(), any())).thenReturn(Optional.of(VoteDirection.UP));
        when(gateway.directionOf(COMMENT_ID, VOTER)).thenReturn(VoteDirection.NONE);
        when(gateway.tally(COMMENT_ID)).thenReturn(VoteTally.ZERO);

        AnswerCommentVoteCmd cmd = "cancelUpvote".equals(action)
                ? AnswerCommentVoteCmd.cancelUpvote(COMMENT_ID, VOTER)
                : AnswerCommentVoteCmd.cancelDownvote(COMMENT_ID, VOTER);

        assertThat(service.execute(cmd)).isNotNull();

        // 撤票必须放行，否则互黑后无法收回历史投票
        verify(userFacade, never()).checkBlockedPairs(any());
        verify(gateway).retract(anyLong(), anyLong(), any());
    }

    @Test
    void selfVoteIsRejectedBeforeTheBlockQuery() {
        when(commentService.voteRef(COMMENT_ID))
                .thenReturn(new AnswerCommentRef(COMMENT_ID, ANSWER_ID, QUESTION_ID, VOTER, "摘要"));

        assertThatThrownBy(() -> service.execute(AnswerCommentVoteCmd.upvote(COMMENT_ID, VOTER)))
                .isInstanceOf(BizException.class)
                .hasMessage("不能给自己的评论投票");

        verify(userFacade, never()).checkBlockedPairs(any());
    }
}

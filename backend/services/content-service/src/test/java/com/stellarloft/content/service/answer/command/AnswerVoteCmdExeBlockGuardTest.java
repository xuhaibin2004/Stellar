package com.stellarloft.content.service.answer.command;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.gateway.AnswerVoteGateway;
import com.stellarloft.content.service.AnswerService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.AnswerRef;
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
 * 回答投票的拉黑拦截：投票（赞同 / 反对，含切换）拦，撤票放行。
 */
class AnswerVoteCmdExeBlockGuardTest {

    private static final long ANSWER_ID = 100L;
    private static final long QUESTION_ID = 200L;
    private static final long VOTER = 7L;
    private static final long ANSWER_AUTHOR = 8L;

    private AnswerVoteGateway gateway;
    private AnswerService answerService;
    private UserFacade userFacade;
    private AnswerVoteCmdExe service;

    @BeforeEach
    void setUp() {
        gateway = mock(AnswerVoteGateway.class);
        answerService = mock(AnswerService.class);
        QuestionService questionService = mock(QuestionService.class);
        userFacade = mock(UserFacade.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new AnswerVoteCmdExe(gateway, answerService, questionService, userFacade,
                mock(ApplicationEventPublisher.class), txManager, new ContentBlockGuard(userFacade));
        when(userFacade.requireActiveUser(VOTER))
                .thenReturn(new UserBrief(VOTER, "voter", "Voter", null, "USER"));
        when(answerService.voteRef(ANSWER_ID))
                .thenReturn(new AnswerRef(ANSWER_ID, QUESTION_ID, ANSWER_AUTHOR, "summary", "PUBLISHED"));
        when(questionService.requirePublishedRef(QUESTION_ID))
                .thenReturn(new QuestionRef(QUESTION_ID, 9L, "title", false));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of());
    }

    @Test
    void upvoteIsRejectedWhenAnswerAuthorBlockedTheVoter() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(ANSWER_AUTHOR, VOTER)));

        assertThatThrownBy(() -> service.execute(AnswerVoteCmd.upvote(ANSWER_ID, VOTER)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        // 拦截发生在事务之前：没有任何票行写入
        verify(gateway, never()).cast(anyLong(), anyLong(), any());
        verify(gateway, never()).retract(anyLong(), anyLong(), any());
    }

    @Test
    void downvoteIsRejectedTooSoMaliciousDownvotingIsClosed() {
        // 点踩同样必须拦：否则拉黑后仍能持续拉低对方得分排序
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(VOTER, ANSWER_AUTHOR)));

        assertThatThrownBy(() -> service.execute(AnswerVoteCmd.downvote(ANSWER_ID, VOTER)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.ACTOR_BLOCKED_MESSAGE);

        verify(gateway, never()).cast(anyLong(), anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"cancelUpvote", "cancelDownvote"})
    void retractIsNeverBlocked(String action) {
        when(userFacade.checkBlockedPairs(any()))
                .thenReturn(Set.of(new BlockPair(ANSWER_AUTHOR, VOTER), new BlockPair(VOTER, ANSWER_AUTHOR)));
        when(gateway.retract(anyLong(), anyLong(), any())).thenReturn(Optional.of(
                com.stellarloft.content.domain.vo.VoteDirection.UP));
        when(gateway.tally(ANSWER_ID))
                .thenReturn(new com.stellarloft.content.domain.vo.VoteTally(0, 0));

        AnswerVoteCmd cmd = "cancelUpvote".equals(action)
                ? AnswerVoteCmd.cancelUpvote(ANSWER_ID, VOTER)
                : AnswerVoteCmd.cancelDownvote(ANSWER_ID, VOTER);

        assertThat(service.execute(cmd)).isNotNull();

        // 撤票必须放行，否则互黑后无法收回历史投票
        verify(userFacade, never()).checkBlockedPairs(any());
        verify(gateway).retract(anyLong(), anyLong(), any());
    }

    @Test
    void selfVoteIsRejectedBeforeTheBlockQuery() {
        when(answerService.voteRef(ANSWER_ID))
                .thenReturn(new AnswerRef(ANSWER_ID, QUESTION_ID, VOTER, "summary", "PUBLISHED"));

        assertThatThrownBy(() -> service.execute(AnswerVoteCmd.upvote(ANSWER_ID, VOTER)))
                .isInstanceOf(BizException.class)
                .hasMessage("不能给自己的回答投票");

        verify(userFacade, never()).checkBlockedPairs(any());
    }
}

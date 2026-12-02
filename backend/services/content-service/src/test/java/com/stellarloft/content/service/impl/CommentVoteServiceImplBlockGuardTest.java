package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.event.CommentVotedEvent;
import com.stellarloft.content.map.CommentMapper;
import com.stellarloft.content.map.CommentVoteMapper;
import com.stellarloft.content.service.CommentService;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.CommentRef;
import com.stellarloft.content.vo.PostRef;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.UserBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 帖子评论投票的拉黑拦截：赞 / 踩拦，撤票放行。
 */
class CommentVoteServiceImplBlockGuardTest {

    private static final long COMMENT_ID = 100L;
    private static final long POST_ID = 200L;
    private static final long VOTER = 7L;
    private static final long COMMENT_AUTHOR = 8L;

    private CommentVoteMapper voteMapper;
    private CommentMapper commentMapper;
    private CommentService commentService;
    private UserFacade userFacade;
    private ApplicationEventPublisher eventPublisher;
    private CommentVoteServiceImpl service;

    @BeforeEach
    void setUp() {
        voteMapper = mock(CommentVoteMapper.class);
        commentMapper = mock(CommentMapper.class);
        commentService = mock(CommentService.class);
        PostService postService = mock(PostService.class);
        userFacade = mock(UserFacade.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new CommentVoteServiceImpl(voteMapper, commentMapper, commentService, postService,
                userFacade, eventPublisher, txManager, new ContentBlockGuard(userFacade));

        when(userFacade.requireActiveUser(VOTER))
                .thenReturn(new UserBrief(VOTER, "voter", "Voter", null, "USER"));
        when(commentService.voteRef(COMMENT_ID))
                .thenReturn(new CommentRef(COMMENT_ID, POST_ID, COMMENT_AUTHOR, "摘要"));
        when(postService.requirePublishedRef(POST_ID))
                .thenReturn(new PostRef(POST_ID, 9L, "标题", false));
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
                .thenReturn(new CommentRef(COMMENT_ID, POST_ID, VOTER, "摘要"));

        assertThatThrownBy(() -> service.upvote(COMMENT_ID, VOTER))
                .isInstanceOf(BizException.class)
                .hasMessage("不能给自己的评论投票");

        verify(userFacade, never()).checkBlockedPairs(any());
    }

    @Test
    void upvoteRetriesTransientDeadlockAndPublishesExactlyOneEvent() {
        when(voteMapper.switchToUpvote(COMMENT_ID, VOTER)).thenReturn(0);
        when(voteMapper.insertUpvoteIfAbsent(anyLong(), anyLong(), anyLong()))
                .thenThrow(new DeadlockLoserDataAccessException("deadlock", null))
                .thenThrow(new CannotAcquireLockException("lock wait timeout"))
                .thenReturn(1);

        assertThat(service.upvote(COMMENT_ID, VOTER).myVote()).isEqualTo(CommentVoteServiceImpl.VOTE_UP);

        verify(voteMapper, times(3)).insertUpvoteIfAbsent(anyLong(), anyLong(), anyLong());
        verify(eventPublisher, times(1)).publishEvent(any(CommentVotedEvent.class));
    }

    @Test
    void upvoteRethrowsAfterThreeConsecutiveLockConflicts() {
        when(voteMapper.switchToUpvote(COMMENT_ID, VOTER)).thenReturn(0);
        when(voteMapper.insertUpvoteIfAbsent(anyLong(), anyLong(), anyLong()))
                .thenThrow(new CannotAcquireLockException("lock wait timeout"));

        assertThatThrownBy(() -> service.upvote(COMMENT_ID, VOTER))
                .isInstanceOf(CannotAcquireLockException.class);

        verify(voteMapper, times(3)).insertUpvoteIfAbsent(anyLong(), anyLong(), anyLong());
        verify(eventPublisher, never()).publishEvent(any());
    }
}

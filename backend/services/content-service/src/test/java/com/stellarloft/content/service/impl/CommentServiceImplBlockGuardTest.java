package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.CommentCreateRequest;
import com.stellarloft.content.entity.Comment;
import com.stellarloft.content.map.CommentMapper;
import com.stellarloft.content.map.CommentVoteMapper;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.support.CommentRateLimiter;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.PostRef;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.api.UserBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 帖子评论创建入口的拉黑拦截。
 *
 * <p>用真实的 {@link ContentBlockGuard} + mock 的 {@link UserFacade}，
 * 这样既验证了守卫的行为，也验证了它在调用链中的位置（先于配额与限流）。
 */
class CommentServiceImplBlockGuardTest {

    private static final long POST_ID = 1L;
    private static final long AUTHOR = 10L;
    private static final long POST_AUTHOR = 20L;
    private static final long PARENT_AUTHOR = 30L;

    private CommentMapper commentMapper;
    private PostService postService;
    private UserFacade userFacade;
    private CommentRateLimiter rateLimiter;
    private ContentQuotaService quotaService;
    private CommentServiceImpl service;

    @BeforeEach
    void setUp() {
        commentMapper = mock(CommentMapper.class);
        postService = mock(PostService.class);
        userFacade = mock(UserFacade.class);
        rateLimiter = mock(CommentRateLimiter.class);
        quotaService = mock(ContentQuotaService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new CommentServiceImpl(commentMapper, postService, userFacade, rateLimiter,
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(MentionService.class), mock(CommentVoteMapper.class),
                new TransactionTemplate(txManager), quotaService,
                mock(ContentCascadeDeleteService.class), new ContentBlockGuard(userFacade));
        when(postService.requireCommentableRef(POST_ID))
                .thenReturn(new PostRef(POST_ID, POST_AUTHOR, "Title", false));
        when(userFacade.requireActiveUser(AUTHOR))
                .thenReturn(new UserBrief(AUTHOR, "actor", "Actor", null, "USER"));
        when(userFacade.levelOf(AUTHOR)).thenReturn(ReputationLevel.of(0));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of());
    }

    @Test
    void blockedCommentIsRejectedBeforeQuotaAndRateLimit() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(POST_AUTHOR, AUTHOR)));

        assertThatThrownBy(() -> service.create(POST_ID, AUTHOR, new CommentCreateRequest("hi", null)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        // 铁律：被拦截的请求不消耗每日创作配额、不触发限流、不写评论
        verify(quotaService, never()).reserve(anyLong(), any(), any());
        verify(rateLimiter, never()).tryAcquire(anyLong());
        verify(commentMapper, never()).insert(any(Comment.class));
    }

    @Test
    void guardRunsBeforeRateLimiterAndQuotaReserve() {
        // 让 create 走完：mock 的 insert 回填主键，随后的 requireComment 才能取到行
        when(commentMapper.insert(any(Comment.class))).thenAnswer(inv -> {
            Comment row = inv.getArgument(0);
            row.setId(700L);
            return 1;
        });
        Comment saved = new Comment();
        saved.setId(700L);
        saved.setPostId(POST_ID);
        saved.setAuthorId(AUTHOR);
        when(commentMapper.selectById(700L)).thenReturn(saved);

        service.create(POST_ID, AUTHOR, new CommentCreateRequest("hi", null));

        InOrder order = inOrder(userFacade, rateLimiter, quotaService);
        order.verify(userFacade).checkBlockedPairs(any());
        order.verify(rateLimiter).tryAcquire(AUTHOR);
        order.verify(quotaService).reserve(anyLong(), any(), any());
    }

    @Test
    void exhaustedQuotaFailsBeforeRateLimitWindowIsConsumed() {
        doThrow(new BizException(ErrorCode.TOO_MANY_REQUESTS, "已达今日评论配额"))
                .when(quotaService).checkAvailable(anyLong(), any(), any());

        assertThatThrownBy(() -> service.create(POST_ID, AUTHOR, new CommentCreateRequest("hi", null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.TOO_MANY_REQUESTS));

        // 配额已满的用户不应被白扣 60 秒频控窗口
        verify(rateLimiter, never()).tryAcquire(anyLong());
        verify(quotaService, never()).reserve(anyLong(), any(), any());
        verify(commentMapper, never()).insert(any(Comment.class));
    }

    @Test
    void replyAlsoChecksParentCommentAuthor() {
        Comment parent = new Comment();
        parent.setId(500L);
        parent.setPostId(POST_ID);
        parent.setAuthorId(PARENT_AUTHOR);
        parent.setRootId(null);
        when(commentMapper.selectById(500L)).thenReturn(parent);
        // 帖子作者干净，只有父评论作者拉黑了操作者
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(PARENT_AUTHOR, AUTHOR)));

        assertThatThrownBy(() -> service.create(POST_ID, AUTHOR, new CommentCreateRequest("hi", 500L)))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE);

        verify(commentMapper, never()).insert(any(Comment.class));
    }

    @Test
    void crossPostParentIsRejectedAsNotFoundBeforeBlockCheck() {
        // 跨帖回复必须先按 20004 处理，不能因为拉黑提前暴露其他帖子的评论存在性
        Comment foreign = new Comment();
        foreign.setId(600L);
        foreign.setPostId(999L);
        foreign.setAuthorId(PARENT_AUTHOR);
        when(commentMapper.selectById(600L)).thenReturn(foreign);

        assertThatThrownBy(() -> service.create(POST_ID, AUTHOR, new CommentCreateRequest("hi", 600L)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(userFacade, never()).checkBlockedPairs(any());
        verify(commentMapper, never()).insert(any(Comment.class));
    }
}

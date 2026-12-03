package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Post;
import com.stellarloft.content.map.PostMapper;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.PostViewService;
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
 * {@code PostServiceImpl#approveRejectedFromAppeal} 的单元测试：覆盖申诉系统 Phase 2 的
 * REJECTED -> PUBLISHED 恢复发布能力（幂等、锁序、计数口径）。
 */
class PostServiceImplAppealRestoreTest {

    private static final long POST_ID = 1L;
    private static final long AUTHOR_ID = 10L;
    private static final long BOARD_ID = 5L;

    private PostMapper postMapper;
    private BoardService boardService;
    private MentionService mentionService;
    private ApplicationEventPublisher eventPublisher;
    private PostServiceImpl service;

    @BeforeEach
    void setUp() {
        // 纯 Mockito 装配没有 MyBatis-Plus 容器：LambdaUpdateWrapper 需要先注册实体的 TableInfo 缓存，
        // 否则 set(Post::getStatus, ...) 会抛 "can not find lambda cache for this entity"
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Post.class);
        postMapper = mock(PostMapper.class);
        boardService = mock(BoardService.class);
        mentionService = mock(MentionService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        Board board = Board.create("b", "B", "d", 0);
        board.setId(BOARD_ID);
        when(boardService.requireByIdForUpdate(BOARD_ID)).thenReturn(board);
        when(postMapper.update(any(), any())).thenReturn(1);

        service = new PostServiceImpl(
                postMapper,
                mock(PostTagMapper.class),
                boardService,
                mock(TagService.class),
                mock(TagFollowService.class),
                mock(UserFacade.class),
                mock(PostViewService.class),
                mock(SensitiveContentGuard.class),
                mock(ReviewPolicy.class),
                mentionService,
                eventPublisher,
                new TransactionTemplate(txManager),
                mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class));
    }

    private static Post post(String status) {
        Post post = new Post();
        post.setId(POST_ID);
        post.setAuthorId(AUTHOR_ID);
        post.setBoardId(BOARD_ID);
        post.setTitle("标题");
        post.setStatus(status);
        return post;
    }

    @Test
    void rejectedPostIsRestoredToPublishedAndCountsIncrementedOnce() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(Post.STATUS_REJECTED));
        when(postMapper.selectByIdForUpdate(POST_ID)).thenReturn(post(Post.STATUS_REJECTED));

        AppealRestoreOutcome outcome = service.approveRejectedFromAppeal(POST_ID);

        assertThat(outcome).isEqualTo(AppealRestoreOutcome.RESTORED);
        verify(postMapper).update(any(), any());
        // 板块计数 +1（一次性，REJECTED 期间从未计过）
        verify(boardService).adjustPostCount(BOARD_ID, 1);
        verify(eventPublisher, times(1)).publishEvent(any(Object.class));
        verify(mentionService).onPostPublished(eq(POST_ID), eq(AUTHOR_ID), any(), any());
    }

    @Test
    void alreadyPublishedPostIsIdempotentAndNeverDoubleCounts() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(Post.STATUS_PUBLISHED));
        when(postMapper.selectByIdForUpdate(POST_ID)).thenReturn(post(Post.STATUS_PUBLISHED));

        AppealRestoreOutcome outcome = service.approveRejectedFromAppeal(POST_ID);

        assertThat(outcome).isEqualTo(AppealRestoreOutcome.ALREADY_RESTORED);
        verify(postMapper, never()).update(any(), any());
        verify(boardService, never()).adjustPostCount(anyLong(), anyInt());
        verify(eventPublisher, never()).publishEvent(any(Object.class));
        verify(mentionService, never()).onPostPublished(any(), any(), any(), any());
    }

    @Test
    void draftPostThrowsStateNotAllowed() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(Post.STATUS_DRAFT));
        when(postMapper.selectByIdForUpdate(POST_ID)).thenReturn(post(Post.STATUS_DRAFT));

        assertThatThrownBy(() -> service.approveRejectedFromAppeal(POST_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(postMapper, never()).update(any(), any());
    }

    @Test
    void hiddenPostThrowsStateNotAllowed() {
        when(postMapper.selectById(POST_ID)).thenReturn(post(Post.STATUS_HIDDEN));
        when(postMapper.selectByIdForUpdate(POST_ID)).thenReturn(post(Post.STATUS_HIDDEN));

        assertThatThrownBy(() -> service.approveRejectedFromAppeal(POST_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(postMapper, never()).update(any(), any());
    }

    @Test
    void boardDriftUnderLockIsRejected() {
        Post before = post(Post.STATUS_REJECTED);
        Post locked = post(Post.STATUS_REJECTED);
        locked.setBoardId(6L);
        when(postMapper.selectById(POST_ID)).thenReturn(before);
        when(postMapper.selectByIdForUpdate(POST_ID)).thenReturn(locked);

        assertThatThrownBy(() -> service.approveRejectedFromAppeal(POST_ID))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(postMapper, never()).update(any(), any());
    }
}

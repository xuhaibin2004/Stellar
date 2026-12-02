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
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PostServiceImplConcurrencyTest {

    @Test
    void setHiddenLocksPostBeforeChangingState() {
        PostMapper postMapper = mock(PostMapper.class);
        Post post = new Post();
        post.setId(1L);
        post.setAuthorId(10L);
        post.setBoardId(5L);
        post.setStatus(Post.STATUS_PUBLISHED);
        Board board = new Board();
        board.setId(5L);
        board.setIsActive(1);
        BoardService boardService = mock(BoardService.class);
        when(postMapper.selectById(1L)).thenReturn(post);
        when(postMapper.selectByIdForUpdate(1L)).thenReturn(post);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(board);
        when(postMapper.update(any(), any())).thenReturn(1);

        PostServiceImpl service = new PostServiceImpl(
                postMapper,
                mock(PostTagMapper.class),
                boardService,
                mock(TagService.class),
                mock(TagFollowService.class),
                mock(UserFacade.class),
                mock(PostViewService.class),
                mock(SensitiveContentGuard.class),
                mock(ReviewPolicy.class),
                mock(MentionService.class),
                mock(ApplicationEventPublisher.class),
                mock(TransactionTemplate.class),
                mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class));

        service.setHidden(1L, true);

        InOrder order = inOrder(boardService, postMapper);
        order.verify(boardService).requireByIdForUpdate(5L);
        order.verify(postMapper).selectByIdForUpdate(1L);
        verify(postMapper).update(any(), any());
    }

    @Test
    void setHiddenRejectsBoardDriftDetectedUnderLock() {
        PostMapper postMapper = mock(PostMapper.class);
        Post before = new Post();
        before.setId(1L);
        before.setAuthorId(10L);
        before.setBoardId(5L);
        before.setStatus(Post.STATUS_PUBLISHED);
        // 并发换版：加锁后读到的行已经挂到板块 6
        Post locked = new Post();
        locked.setId(1L);
        locked.setAuthorId(10L);
        locked.setBoardId(6L);
        locked.setStatus(Post.STATUS_PUBLISHED);
        Board board = new Board();
        board.setId(5L);
        board.setIsActive(1);
        BoardService boardService = mock(BoardService.class);
        when(postMapper.selectById(1L)).thenReturn(before);
        when(postMapper.selectByIdForUpdate(1L)).thenReturn(locked);
        when(boardService.requireByIdForUpdate(5L)).thenReturn(board);

        PostServiceImpl service = new PostServiceImpl(
                postMapper,
                mock(PostTagMapper.class),
                boardService,
                mock(TagService.class),
                mock(TagFollowService.class),
                mock(UserFacade.class),
                mock(PostViewService.class),
                mock(SensitiveContentGuard.class),
                mock(ReviewPolicy.class),
                mock(MentionService.class),
                mock(ApplicationEventPublisher.class),
                mock(TransactionTemplate.class),
                mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class));

        assertThatThrownBy(() -> service.setHidden(1L, true))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        verify(postMapper, never()).update(any(), any());
    }
}

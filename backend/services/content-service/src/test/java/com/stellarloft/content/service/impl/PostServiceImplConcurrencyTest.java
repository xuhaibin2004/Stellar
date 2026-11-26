package com.stellarloft.content.service.impl;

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
import com.stellarloft.content.service.TagService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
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
}

package com.stellarloft.content.service.impl;

import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.Comment;
import com.stellarloft.content.map.CommentMapper;
import com.stellarloft.content.map.CommentVoteMapper;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.support.CommentRateLimiter;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.identity.api.UserBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CommentServiceImplConcurrencyTest {

    private CommentMapper commentMapper;
    private PostService postService;
    private ContentCascadeDeleteService cascadeDeleteService;
    private CommentServiceImpl service;

    @BeforeEach
    void setUp() {
        commentMapper = mock(CommentMapper.class);
        postService = mock(PostService.class);
        cascadeDeleteService = mock(ContentCascadeDeleteService.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.requireActiveUser(10L))
                .thenReturn(new UserBrief(10L, "user", "User", null, "USER"));
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new CommentServiceImpl(
                commentMapper,
                postService,
                userFacade,
                mock(CommentRateLimiter.class),
                mock(ApplicationEventPublisher.class),
                mock(SensitiveContentGuard.class),
                mock(MentionService.class),
                mock(CommentVoteMapper.class),
                new TransactionTemplate(txManager),
                mock(ContentQuotaService.class),
                cascadeDeleteService,
                mock(ContentBlockGuard.class));
    }

    @Test
    void rootDeleteLocksRootBeforeCascadeAndUsesReturnedRowCountAsDelta() {
        Comment root = comment(100L, null);
        when(commentMapper.selectById(100L)).thenReturn(root);
        when(commentMapper.selectByIdForUpdate(100L)).thenReturn(root);
        when(cascadeDeleteService.deletePostComment(100L)).thenReturn(3);

        service.delete(100L, 10L);

        InOrder order = inOrder(commentMapper, cascadeDeleteService, postService);
        order.verify(commentMapper).selectByIdForUpdate(100L);
        order.verify(cascadeDeleteService).deletePostComment(100L);
        order.verify(postService).adjustCommentCount(1L, -3);
    }

    @Test
    void replyDeleteLocksRootBeforeReplyAndUsesReturnedRowCountAsDelta() {
        Comment root = comment(100L, null);
        Comment reply = comment(101L, 100L);
        when(commentMapper.selectById(101L)).thenReturn(reply);
        when(commentMapper.selectByIdForUpdate(100L)).thenReturn(root);
        when(commentMapper.selectByIdForUpdate(101L)).thenReturn(reply);
        when(cascadeDeleteService.deletePostComment(101L)).thenReturn(1);

        service.delete(101L, 10L);

        InOrder order = inOrder(commentMapper);
        order.verify(commentMapper).selectByIdForUpdate(100L);
        order.verify(commentMapper).selectByIdForUpdate(101L);
        verify(postService).adjustCommentCount(eq(1L), eq(-1));
    }

    private static Comment comment(Long id, Long rootId) {
        Comment comment = new Comment();
        comment.setId(id);
        comment.setPostId(1L);
        comment.setAuthorId(10L);
        comment.setRootId(rootId);
        return comment;
    }
}

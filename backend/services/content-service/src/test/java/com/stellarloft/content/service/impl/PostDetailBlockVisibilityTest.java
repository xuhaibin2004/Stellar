package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单篇详情页的双向拉黑拦截：命中即 404（不泄漏存在性）且不计浏览量；作者本人不受影响。
 */
class PostDetailBlockVisibilityTest {

    private static final long POST_ID = 1L;
    private static final long POST_AUTHOR = 20L;
    private static final long VIEWER = 10L;

    private PostMapper postMapper;
    private UserFacade userFacade;
    private PostViewService postViewService;
    private PostServiceImpl service;

    @BeforeEach
    void setUp() {
        postMapper = mock(PostMapper.class);
        userFacade = mock(UserFacade.class);
        postViewService = mock(PostViewService.class);
        BoardService boardService = mock(BoardService.class);
        when(boardService.findByIds(any())).thenReturn(Map.of());
        when(userFacade.findBriefs(any())).thenReturn(Map.of());
        service = new PostServiceImpl(postMapper, mock(PostTagMapper.class), boardService,
                mock(TagService.class), mock(TagFollowService.class), userFacade, postViewService,
                mock(SensitiveContentGuard.class), mock(ReviewPolicy.class), mock(MentionService.class),
                mock(ApplicationEventPublisher.class), new TransactionTemplate(mock(PlatformTransactionManager.class)),
                mock(ContentQuotaService.class), mock(ContentCascadeDeleteService.class));
        when(postMapper.selectVisibleById(POST_ID, VIEWER)).thenReturn(publishedPost());
        when(postMapper.selectVisibleById(POST_ID, POST_AUTHOR)).thenReturn(publishedPost());
    }

    @Test
    void blockedViewerGetsNotFoundWithoutCountingAView() {
        when(userFacade.listBlockedRelationIds(VIEWER)).thenReturn(List.of(POST_AUTHOR));

        assertThatThrownBy(() -> service.getDetail(POST_ID, VIEWER, "127.0.0.1"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        verify(postViewService, never()).recordView(anyLong(), any(), any());
    }

    @Test
    void authorStillReadsOwnPostEvenWhenRelationsAreBlocked() {
        when(postViewService.recordView(POST_ID, POST_AUTHOR, "127.0.0.1")).thenReturn(true);

        assertThat(service.getDetail(POST_ID, POST_AUTHOR, "127.0.0.1").id()).isEqualTo(POST_ID);

        verify(userFacade, never()).listBlockedRelationIds(POST_AUTHOR);
        verify(postViewService).recordView(POST_ID, POST_AUTHOR, "127.0.0.1");
    }

    private static Post publishedPost() {
        Post post = new Post();
        post.setId(POST_ID);
        post.setAuthorId(POST_AUTHOR);
        post.setBoardId(3L);
        post.setTitle("标题");
        post.setSummary("摘要");
        post.setContentMd("正文");
        post.setStatus(Post.STATUS_PUBLISHED);
        post.setViewCount(0);
        post.setLikeCount(0);
        post.setCommentCount(0);
        post.setFavoriteCount(0);
        post.setIsPinned(0);
        post.setIsFeatured(0);
        post.setIsLocked(0);
        return post;
    }
}

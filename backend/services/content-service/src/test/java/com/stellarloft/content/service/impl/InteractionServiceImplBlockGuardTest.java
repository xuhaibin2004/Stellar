package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.entity.PostLike;
import com.stellarloft.content.map.FavoritePostQueryMapper;
import com.stellarloft.content.map.PostFavoriteMapper;
import com.stellarloft.content.map.PostLikeMapper;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.PostRef;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.UserBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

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
 * 点赞 / 收藏的双向拉黑拦截：投票类操作拦截、撤回类操作放行。
 *
 * <p>同样用真实 {@link ContentBlockGuard}，保证拦截发生在事务与计数写入之前。
 */
class InteractionServiceImplBlockGuardTest {

    private static final long POST_ID = 500L;
    private static final long USER = 10L;
    private static final long POST_AUTHOR = 20L;

    private PostLikeMapper postLikeMapper;
    private PostService postService;
    private UserFacade userFacade;
    private ApplicationEventPublisher eventPublisher;
    private InteractionServiceImpl service;

    @BeforeEach
    void setUp() {
        postLikeMapper = mock(PostLikeMapper.class);
        postService = mock(PostService.class);
        userFacade = mock(UserFacade.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new InteractionServiceImpl(postLikeMapper, mock(PostFavoriteMapper.class),
                mock(FavoritePostQueryMapper.class), postService, userFacade, eventPublisher,
                new TransactionTemplate(txManager), new ContentBlockGuard(userFacade));
        when(postService.requirePublishedRef(POST_ID))
                .thenReturn(new PostRef(POST_ID, POST_AUTHOR, "Title", false));
        when(userFacade.requireActiveUser(USER))
                .thenReturn(new UserBrief(USER, "actor", "Actor", null, "USER"));
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of());
        // 响应回显计数：服务在操作后重新读 t_post 的互动计数
        when(postService.getInteractionCounts(anyLong()))
                .thenReturn(new com.stellarloft.content.service.PostInteractionCounts(0, 0));
    }

    @Test
    void likeIsRejectedWhenPostAuthorBlockedTheActor() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(POST_AUTHOR, USER)));

        assertThatThrownBy(() -> service.like(POST_ID, USER))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));

        verify(postLikeMapper, never()).insert(any(PostLike.class));
        verify(postService, never()).adjustLikeCount(anyLong(), any(Integer.class));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void likeIsRejectedWhenActorBlockedThePostAuthor() {
        // 双向：A 拉黑 B 之后也不能去 B 的帖子点赞（堵住单向霸凌）
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(USER, POST_AUTHOR)));

        assertThatThrownBy(() -> service.like(POST_ID, USER))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.ACTOR_BLOCKED_MESSAGE);

        verify(postLikeMapper, never()).insert(any(PostLike.class));
    }

    @Test
    void unlikeIsNeverBlockedSoHistoryCanBeRetracted() {
        when(userFacade.checkBlockedPairs(any()))
                .thenReturn(Set.of(new BlockPair(USER, POST_AUTHOR), new BlockPair(POST_AUTHOR, USER)));
        when(postLikeMapper.delete(any())).thenReturn(1);

        assertThat(service.unlike(POST_ID, USER).liked()).isFalse();

        // 撤回历史点赞必须始终可用，否则互黑后用户无法清理自己的互动记录
        verify(userFacade, never()).checkBlockedPairs(any());
        verify(postService).adjustLikeCount(POST_ID, -1);
    }

    @Test
    void favoriteIsRejectedWhenBlocked() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(POST_AUTHOR, USER)));

        assertThatThrownBy(() -> service.favorite(POST_ID, USER))
                .isInstanceOf(BizException.class)
                .hasMessage(ContentBlockGuard.TARGET_BLOCKED_MESSAGE);
    }

    @Test
    void unfavoriteIsNeverBlocked() {
        when(userFacade.checkBlockedPairs(any())).thenReturn(Set.of(new BlockPair(POST_AUTHOR, USER)));

        assertThat(service.unfavorite(POST_ID, USER).favorited()).isFalse();

        verify(userFacade, never()).checkBlockedPairs(any());
    }

    @Test
    void selfLikeIsRejectedBeforeTheBlockQuery() {
        // 自赞校验先于拉黑校验：目标被过滤掉后不该有任何 RPC
        when(postService.requirePublishedRef(POST_ID))
                .thenReturn(new PostRef(POST_ID, USER, "Title", false));

        assertThatThrownBy(() -> service.like(POST_ID, USER))
                .isInstanceOf(BizException.class)
                .hasMessage("不能给自己的帖子点赞");

        verify(userFacade, never()).checkBlockedPairs(any());
    }
}

package com.stellarloft.content.service.impl;

import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.entity.PostLike;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import com.stellarloft.content.map.FavoritePostQueryMapper;
import com.stellarloft.content.map.PostFavoriteMapper;
import com.stellarloft.content.map.PostLikeMapper;
import com.stellarloft.content.service.PostInteractionCounts;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.LikeToggleResponse;
import com.stellarloft.content.vo.PostRef;
import com.stellarloft.identity.api.ReputationAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InteractionServiceImplTest {

    private PostLikeMapper postLikeMapper;
    private PostService postService;
    private UserFacade userFacade;
    private ApplicationEventPublisher eventPublisher;
    private PlatformTransactionManager txManager;
    private InteractionServiceImpl service;

    @BeforeEach
    void setUp() {
        postLikeMapper = mock(PostLikeMapper.class);
        postService = mock(PostService.class);
        userFacade = mock(UserFacade.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());
        service = new InteractionServiceImpl(
                postLikeMapper,
                mock(PostFavoriteMapper.class),
                mock(FavoritePostQueryMapper.class),
                postService,
                userFacade,
                eventPublisher,
                new TransactionTemplate(txManager),
                mock(ContentBlockGuard.class));
    }

    @Test
    void validatesUserOutsideTransactionAndSyncsAuthorMetricsViaAfterCommitEvent() {
        when(postService.requirePublishedRef(500L))
                .thenReturn(new PostRef(500L, 99L, "Title", false));
        when(postLikeMapper.selectCount(any())).thenReturn(0L);
        when(postService.getInteractionCounts(500L)).thenReturn(new PostInteractionCounts(1, 0));

        LikeToggleResponse resp = service.like(500L, 10L);

        assertThat(resp.liked()).isTrue();
        assertThat(resp.likeCount()).isEqualTo(1);

        InOrder order = inOrder(userFacade, txManager);
        order.verify(userFacade).requireActiveUser(10L);
        order.verify(txManager).getTransaction(any(TransactionDefinition.class));

        verify(userFacade, never()).adjustLikeReceivedCount(anyLong(), anyInt());
        verify(userFacade, never()).adjustReputation(anyLong(), any(), any(), any());

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(2)).publishEvent(events.capture());
        assertThat(events.getAllValues()).anyMatch(PostLikedEvent.class::isInstance);
        UserInteractionSyncEvent syncEvent = events.getAllValues().stream()
                .filter(UserInteractionSyncEvent.class::isInstance)
                .map(UserInteractionSyncEvent.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(syncEvent.commands()).containsExactly(
                new UserInteractionSyncEvent.AdjustLikeReceivedCount(99L, 1),
                new UserInteractionSyncEvent.AdjustReputation(99L, ReputationAction.POST_LIKED, "POST", 500L));
    }

    @Test
    void concurrentLikeDuplicateKeyIsIdempotentNoOp() {
        when(postService.requirePublishedRef(500L))
                .thenReturn(new PostRef(500L, 99L, "Title", false));
        when(postLikeMapper.selectCount(any())).thenReturn(0L);
        doThrow(new DuplicateKeyException("uk_post_user")).when(postLikeMapper).insert(any(PostLike.class));
        when(postService.getInteractionCounts(500L)).thenReturn(new PostInteractionCounts(1, 0));

        LikeToggleResponse resp = service.like(500L, 10L);

        assertThat(resp.liked()).isTrue();
        verify(postLikeMapper, never()).selectCount(any());
        verify(postService, never()).adjustLikeCount(anyLong(), anyInt());
        verify(eventPublisher, never()).publishEvent(any());
    }
}

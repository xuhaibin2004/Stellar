package com.stellarloft.content.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.cache.InMemoryCacheStore;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.content.support.RecommendationCacheInvalidator;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.map.RecommendationMapper;
import com.stellarloft.content.support.RecommendationPostRow;
import com.stellarloft.content.support.RecommendationSourceRow;
import com.stellarloft.content.support.RecommendationTagRow;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.RecommendedPostResponse;
import com.stellarloft.content.vo.RelatedPostResponse;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecommendationServiceImplTest {

    @Test
    void feedRequiresLogin() {
        RecommendationServiceImpl service = new RecommendationServiceImpl(
                mock(RecommendationMapper.class), mock(UserFacade.class));

        assertThatThrownBy(() -> service.recommendedPosts(null, 1, 10))
                .isInstanceOf(BizException.class)
                .extracting(error -> ((BizException) error).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
    }

    @Test
    void feedPagesReuseCacheUntilInvalidation() {
        RecommendationMapper mapper = mock(RecommendationMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        LocalDateTime now = LocalDateTime.now();
        when(userFacade.listFolloweeIds(7L)).thenReturn(List.of());
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of());
        when(mapper.findFeedCandidates(any(), any(), any(), eq(false), anyInt()))
                .thenReturn(List.of(row(1L, now.minusDays(1)), row(2L, now.minusDays(2)),
                        row(3L, now.minusDays(3))));
        JsonCache cache = cache();
        RecommendationServiceImpl service = new RecommendationServiceImpl(mapper, userFacade, cache);

        PageResult<RecommendedPostResponse> first = service.recommendedPosts(7L, 1, 2);
        PageResult<RecommendedPostResponse> second = service.recommendedPosts(7L, 2, 2);

        assertThat(first.total()).isEqualTo(3);
        assertThat(first.list()).extracting(RecommendedPostResponse::post)
                .extracting(PostListItemResponse::id).containsExactly(1L, 2L);
        assertThat(second.list()).extracting(RecommendedPostResponse::post)
                .extracting(PostListItemResponse::id).containsExactly(3L);
        verify(mapper).findFeedCandidates(any(), any(), any(), eq(false), anyInt());
        verify(mapper).findFeedCandidates(any(), any(), any(), eq(true), anyInt());

        new RecommendationCacheInvalidator(cache).invalidateAllAfterCommit();
        service.recommendedPosts(7L, 1, 2);
        verify(mapper, times(2)).findFeedCandidates(any(), any(), any(), eq(false), anyInt());
        verify(mapper, times(2)).findFeedCandidates(any(), any(), any(), eq(true), anyInt());
    }

    @Test
    void relatedRecomputesAndCapsResults() {
        RecommendationMapper mapper = mock(RecommendationMapper.class);
        RecommendationSourceRow source = new RecommendationSourceRow();
        source.setId(9L);
        source.setBoardId(5L);
        source.setStatus("PUBLISHED");
        LocalDateTime now = LocalDateTime.now();
        RecommendationTagRow tag = new RecommendationTagRow();
        tag.setPostId(1L);
        tag.setTagId(3L);
        tag.setTagName("Java");
        when(mapper.findSourcePost(9L)).thenReturn(source);
        when(mapper.findTagIdsByPostId(9L)).thenReturn(List.of(3L));
        // 候选多于上限（10），用来验证 relatedPosts 按 limit 截断、且不会超过 RELATED_MAX_LIMIT
        List<RecommendationPostRow> candidates = new java.util.ArrayList<>();
        for (long id = 1; id <= 15; id++) {
            candidates.add(row(id, now.minusDays(id)));
        }
        when(mapper.findRelatedCandidates(eq(9L), eq(5L), any(), any(), any(), anyInt())).thenReturn(candidates);
        when(mapper.findTagsByPostIds(any())).thenReturn(List.of(tag));
        RecommendationServiceImpl service = new RecommendationServiceImpl(mapper, mock(UserFacade.class));

        List<RelatedPostResponse> first = service.relatedPosts(9L, 20);
        List<RelatedPostResponse> second = service.relatedPosts(9L, 1);

        assertThat(first).hasSize(10);
        assertThat(first).extracting(RelatedPostResponse::post)
                .extracting(PostListItemResponse::id).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
        assertThat(second).extracting(RelatedPostResponse::post)
                .extracting(PostListItemResponse::id).containsExactly(1L);
        verify(mapper, times(2)).findSourcePost(9L);
    }

    @Test
    void relatedFiltersBlockedAuthorsForLoggedInViewer() {
        RecommendationMapper mapper = mock(RecommendationMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        RecommendationSourceRow source = new RecommendationSourceRow();
        source.setId(9L);
        source.setBoardId(5L);
        source.setStatus("PUBLISHED");
        LocalDateTime now = LocalDateTime.now();
        when(mapper.findSourcePost(9L)).thenReturn(source);
        when(mapper.findTagIdsByPostId(9L)).thenReturn(List.of(3L));
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(20L));
        when(mapper.findRelatedCandidates(eq(9L), eq(5L), any(), any(), eq(List.of()), anyInt()))
                .thenReturn(List.of(row(1L, now.minusDays(1))));
        when(mapper.findTagsByPostIds(any())).thenReturn(List.of());
        RecommendationServiceImpl service = new RecommendationServiceImpl(mapper, userFacade, cache());

        assertThat(service.relatedPosts(9L, 5)).hasSize(1);

        List<RelatedPostResponse> result = service.relatedPosts(9L, 5, 7L);

        assertThat(result).isEmpty();
        verify(userFacade).listBlockedRelationIds(7L);
        verify(mapper).findRelatedCandidates(eq(9L), eq(5L), any(), any(), eq(List.of()), anyInt());
    }

    @Test
    void relatedGuestDoesNotQueryBlockedRelations() {
        RecommendationMapper mapper = mock(RecommendationMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        RecommendationSourceRow source = new RecommendationSourceRow();
        source.setId(9L);
        source.setBoardId(5L);
        source.setStatus("PUBLISHED");
        when(mapper.findSourcePost(9L)).thenReturn(source);
        when(mapper.findTagIdsByPostId(9L)).thenReturn(List.of());
        when(mapper.findRelatedCandidates(eq(9L), eq(5L), any(), any(), eq(List.of()), anyInt()))
                .thenReturn(List.of());
        RecommendationServiceImpl service = new RecommendationServiceImpl(mapper, userFacade);

        List<RelatedPostResponse> result = service.relatedPosts(9L, 5);

        assertThat(result).isEmpty();
        verify(userFacade, org.mockito.Mockito.never()).listBlockedRelationIds(any());
        verify(mapper).findRelatedCandidates(eq(9L), eq(5L), any(), any(), eq(List.of()), anyInt());
    }

    @Test
    void relatedRejectsUnavailableSource() {
        RecommendationMapper mapper = mock(RecommendationMapper.class);
        RecommendationServiceImpl service = new RecommendationServiceImpl(mapper, mock(UserFacade.class));

        assertThatThrownBy(() -> service.relatedPosts(9L, 1))
                .isInstanceOf(BizException.class)
                .extracting(error -> ((BizException) error).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
        verify(mapper).findSourcePost(9L);
    }

    private static JsonCache cache() {
        return new JsonCache(new ObjectMapper().findAndRegisterModules(), new InMemoryCacheStore());
    }

    private static RecommendationPostRow row(Long id, LocalDateTime publishedAt) {
        RecommendationPostRow row = new RecommendationPostRow();
        row.setId(id);
        row.setAuthorId(20L);
        row.setAuthorUsername("u20");
        row.setAuthorNickname("U20");
        row.setBoardId(5L);
        row.setBoardSlug("backend");
        row.setBoardName("Backend");
        row.setTitle("Post " + id);
        row.setSummary("Summary");
        row.setPublishedAt(publishedAt);
        row.setCreatedAt(publishedAt);
        return row;
    }
}

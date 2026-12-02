package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.service.RecommendationService;
import com.stellarloft.content.service.SearchService;
import com.stellarloft.content.support.SearchFilter;
import com.stellarloft.content.vo.RelatedPostResponse;
import com.stellarloft.content.vo.SearchOverviewResponse;
import com.stellarloft.content.vo.SearchPageResponse;
import com.stellarloft.content.vo.SearchSuggestionResponse;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SearchAndRecommendationControllerTest {

    private static final AuthPrincipal USER = new AuthPrincipal(7L, "USER");

    @Test
    void overviewForwardsAuthenticatedViewerId() {
        SearchService searchService = mock(SearchService.class);
        SearchOverviewResponse expected = new SearchOverviewResponse("q", Map.of(), List.of(), null);
        when(searchService.overview("q", 5, 7L, SearchFilter.none())).thenReturn(expected);

        ApiResponse<SearchOverviewResponse> response =
                new SearchController(searchService).overview("q", 5, null, null, null, null, null, null, USER);

        assertThat(response.data()).isSameAs(expected);
        verify(searchService).overview("q", 5, 7L, SearchFilter.none());
    }

    @Test
    void overviewPassesNullForGuest() {
        SearchService searchService = mock(SearchService.class);
        SearchOverviewResponse expected = new SearchOverviewResponse("q", Map.of(), List.of(), null);
        when(searchService.overview("q", 5, null, SearchFilter.none())).thenReturn(expected);

        ApiResponse<SearchOverviewResponse> response =
                new SearchController(searchService).overview("q", 5, null, null, null, null, null, null, null);

        assertThat(response.data()).isSameAs(expected);
        verify(searchService).overview("q", 5, null, SearchFilter.none());
    }

    @Test
    void overviewAssemblesContentFilterFromRequestParams() {
        SearchService searchService = mock(SearchService.class);
        when(searchService.overview(eq("q"), eq(5), any(), any())).thenReturn(
                new SearchOverviewResponse("q", Map.of(), List.of(), null));

        new SearchController(searchService).overview("q", 5, 1L, 2L, 3L,
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), true, null);

        // 自然日闭区间换算：to 的当天全天包含 → toExclusive = 次日 00:00
        ArgumentCaptor<SearchFilter> filter = ArgumentCaptor.forClass(SearchFilter.class);
        verify(searchService).overview(eq("q"), eq(5), any(), filter.capture());
        assertThat(filter.getValue().boardId()).isEqualTo(1L);
        assertThat(filter.getValue().tagId()).isEqualTo(2L);
        assertThat(filter.getValue().authorId()).isEqualTo(3L);
        assertThat(filter.getValue().fromInclusive()).isEqualTo(LocalDateTime.of(2026, 11, 1, 0, 0));
        assertThat(filter.getValue().toExclusive()).isEqualTo(LocalDateTime.of(2026, 12, 1, 0, 0));
        assertThat(filter.getValue().solved()).isTrue();
    }

    @Test
    void suggestForwardsAuthenticatedViewerId() {
        SearchService searchService = mock(SearchService.class);
        List<SearchSuggestionResponse> expected =
                List.of(new SearchSuggestionResponse("tag", 1L, "Java", "标签 · 3 内容", List.of()));
        when(searchService.suggest("q", 8, 7L)).thenReturn(expected);

        ApiResponse<List<SearchSuggestionResponse>> response =
                new SearchController(searchService).suggest("q", 8, USER);

        assertThat(response.data()).isSameAs(expected);
        verify(searchService).suggest("q", 8, 7L);
    }

    @Test
    void suggestPassesNullForGuest() {
        SearchService searchService = mock(SearchService.class);
        when(searchService.suggest("q", 8, null)).thenReturn(List.of());

        ApiResponse<List<SearchSuggestionResponse>> response =
                new SearchController(searchService).suggest("q", 8, null);

        assertThat(response.data()).isEmpty();
        verify(searchService).suggest("q", 8, null);
    }

    @Test
    void searchForwardsAuthenticatedViewerId() {
        SearchService searchService = mock(SearchService.class);
        SearchPageResponse expected = new SearchPageResponse(
                "q", "post", Map.of(), new PageResult<>(List.of(), 0, 1, 10), null, "relevance");
        when(searchService.search("q", "post", 1, 10, "relevance", 7L, SearchFilter.none())).thenReturn(expected);

        ApiResponse<SearchPageResponse> response =
                new SearchController(searchService).search("post", "q", 1, 10, "relevance",
                        null, null, null, null, null, null, USER);

        assertThat(response.data()).isSameAs(expected);
        verify(searchService).search("q", "post", 1, 10, "relevance", 7L, SearchFilter.none());
    }

    @Test
    void searchPassesNullForGuest() {
        SearchService searchService = mock(SearchService.class);
        SearchPageResponse expected = new SearchPageResponse(
                "q", "post", Map.of(), new PageResult<>(List.of(), 0, 1, 10), null, "relevance");
        when(searchService.search("q", "post", 1, 10, "relevance", null, SearchFilter.none())).thenReturn(expected);

        ApiResponse<SearchPageResponse> response =
                new SearchController(searchService).search("post", "q", 1, 10, "relevance",
                        null, null, null, null, null, null, null);

        assertThat(response.data()).isSameAs(expected);
        verify(searchService).search("q", "post", 1, 10, "relevance", null, SearchFilter.none());
    }

    @Test
    void searchForwardsFiltersAndNonDefaultSort() {
        SearchService searchService = mock(SearchService.class);
        when(searchService.search(eq("q"), eq("post"), eq(1), eq(10), anyString(), any(), any())).thenReturn(
                new SearchPageResponse("q", "post", Map.of(),
                        new PageResult<>(List.of(), 0, 1, 10), null, "hot"));

        new SearchController(searchService).search("post", "q", 1, 10, "hot",
                1L, null, null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), null, null);

        ArgumentCaptor<SearchFilter> filter = ArgumentCaptor.forClass(SearchFilter.class);
        verify(searchService).search(eq("q"), eq("post"), eq(1), eq(10), eq("hot"), any(), filter.capture());
        assertThat(filter.getValue().boardId()).isEqualTo(1L);
        assertThat(filter.getValue().fromInclusive()).isEqualTo(LocalDateTime.of(2026, 11, 1, 0, 0));
        assertThat(filter.getValue().toExclusive()).isEqualTo(LocalDateTime.of(2026, 12, 1, 0, 0));
        assertThat(filter.getValue().solved()).isNull();
    }

    @Test
    void relatedForwardsAuthenticatedViewerId() {
        RecommendationService recommendationService = mock(RecommendationService.class);
        List<RelatedPostResponse> expected =
                List.of(new RelatedPostResponse(null, "SAME_TAG", "同标签"));
        when(recommendationService.relatedPosts(9L, 5, 7L)).thenReturn(expected);

        ApiResponse<List<RelatedPostResponse>> response =
                new RecommendationController(recommendationService).related(9L, 5, USER);

        assertThat(response.data()).isSameAs(expected);
        verify(recommendationService).relatedPosts(9L, 5, 7L);
    }

    @Test
    void relatedPassesNullForGuest() {
        RecommendationService recommendationService = mock(RecommendationService.class);
        when(recommendationService.relatedPosts(9L, 5, null)).thenReturn(List.of());

        ApiResponse<List<RelatedPostResponse>> response =
                new RecommendationController(recommendationService).related(9L, 5, null);

        assertThat(response.data()).isEmpty();
        verify(recommendationService).relatedPosts(9L, 5, null);
    }
}

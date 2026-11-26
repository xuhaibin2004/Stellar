package com.stellarloft.content.service.impl;

import com.stellarloft.content.map.SearchMapper;
import com.stellarloft.content.support.PostSearchRow;
import com.stellarloft.content.vo.SearchHighlight;
import com.stellarloft.content.vo.SearchItemResponse;
import com.stellarloft.content.vo.SearchPageResponse;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SearchServiceImplTest {

    private SearchMapper searchMapper;
    private SearchServiceImpl service;

    @BeforeEach
    void setUp() {
        searchMapper = mock(SearchMapper.class);
        service = new SearchServiceImpl(searchMapper);
    }

    @Test
    void fallsBackToLikeWhenFulltextHasNoResultsAndSearchesCompleteBody() {
        when(searchMapper.countPosts(anyString(), anyList(), eq(true))).thenReturn(0);
        when(searchMapper.countPosts(anyString(), anyList(), eq(false))).thenReturn(1);
        PostSearchRow row = row("x".repeat(8000) + " Needle at the end");
        when(searchMapper.searchPosts(anyString(), anyList(), eq(false), eq(false), eq(0), eq(10)))
                .thenReturn(List.of(row));

        SearchPageResponse response = service.search("needle", "post", 1, 10, "relevance");

        assertThat(response.counts()).containsEntry("post", 1);
        assertThat(response.page().list()).singleElement().satisfies(item -> {
            assertThat(item.snippet()).contains("Needle at the end");
            assertThat(item.snippetHighlights()).isNotEmpty();
        });
        verify(searchMapper).countPosts(anyString(), anyList(), eq(true));
        verify(searchMapper).countPosts(anyString(), anyList(), eq(false));
        verify(searchMapper, never()).searchPosts(anyString(), anyList(), eq(true), anyBoolean(), anyInt(), anyInt());
    }

    @Test
    void fulltextCanReturnRowsWithoutLiteralMatchWithoutRetryingLike() {
        when(searchMapper.countPosts(anyString(), anyList(), eq(true))).thenReturn(1);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), eq(false), eq(0), eq(10)))
                .thenReturn(List.of(row("Stemmed words match the fulltext index")));

        SearchItemResponse item = service.search("running", "post", 1, 10, "relevance")
                .page().list().get(0);

        assertThat(item.snippet()).isEqualTo("Stemmed words match the fulltext index");
        assertThat(item.snippetHighlights()).isEmpty();
        verify(searchMapper, never()).countPosts(anyString(), anyList(), eq(false));
        verify(searchMapper, never()).searchPosts(anyString(), anyList(), eq(false), anyBoolean(), anyInt(), anyInt());
    }

    @Test
    void multiTermFallbackUsesCaseInsensitiveHighlights() {
        when(searchMapper.countQuestions(anyString(), anyList(), eq(true))).thenReturn(0);
        when(searchMapper.countQuestions(anyString(), anyList(), eq(false))).thenReturn(1);
        com.stellarloft.content.support.QuestionSearchRow row = new com.stellarloft.content.support.QuestionSearchRow();
        row.setId(20L);
        row.setTitle("Alpha overview");
        row.setContentExcerpt("x".repeat(8000) + " ALPHA beta alphabet");
        when(searchMapper.searchQuestions(anyString(), anyList(), eq(false), eq(false), eq(0), eq(10)))
                .thenReturn(List.of(row));

        SearchItemResponse item = service.search("alpha beta", "question", 1, 10, "relevance")
                .page().list().get(0);

        assertThat(item.snippet()).contains("ALPHA beta alphabet");
        assertThat(item.snippetHighlights()).containsExactly(
                new SearchHighlight(132, 137),
                new SearchHighlight(138, 142),
                new SearchHighlight(143, 148));
        assertThat(item.titleHighlights()).containsExactly(new SearchHighlight(0, 5));
    }

    @Test
    void paginationBeyondLastFulltextResultDoesNotFetchRows() {
        when(searchMapper.countPosts(anyString(), anyList(), eq(true))).thenReturn(1);

        SearchPageResponse response = service.search("needle", "post", 2, 10, "relevance");

        assertThat(response.page().list()).isEmpty();
        verify(searchMapper, never()).searchPosts(anyString(), anyList(), anyBoolean(), anyBoolean(), anyInt(), anyInt());
    }

    @Test
    void contentProjectionsSelectFullMarkdownWithoutTruncation() throws Exception {
        for (String methodName : List.of("searchPosts", "searchQuestions", "searchAnswers")) {
            Method method = SearchMapper.class.getMethod(methodName, String.class, List.class,
                    boolean.class, boolean.class, int.class, int.class);
            String sql = String.join("\n", method.getAnnotation(Select.class).value()).toUpperCase(Locale.ROOT);

            assertThat(sql).contains("CONTENT_MD AS CONTENT_EXCERPT").doesNotContain("LEFT(", "SUBSTRING(");
        }
    }

    private static PostSearchRow row(String content) {
        PostSearchRow row = new PostSearchRow();
        row.setId(10L);
        row.setTitle("A title");
        row.setContentExcerpt(content);
        return row;
    }
}

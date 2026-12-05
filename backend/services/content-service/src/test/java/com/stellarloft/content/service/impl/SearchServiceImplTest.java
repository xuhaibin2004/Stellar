package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.map.SearchMapper;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.support.AnswerSearchRow;
import com.stellarloft.content.support.PostSearchRow;
import com.stellarloft.content.support.QuestionSearchRow;
import com.stellarloft.content.support.SearchFilter;
import com.stellarloft.content.support.SearchTagRow;
import com.stellarloft.content.support.TagRow;
import com.stellarloft.identity.api.UserSearchItem;
import com.stellarloft.identity.api.UserSearchPage;
import com.stellarloft.content.vo.SearchHighlight;
import com.stellarloft.content.vo.SearchItemResponse;
import com.stellarloft.content.vo.SearchPageResponse;
import com.stellarloft.content.vo.SearchTagBrief;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SearchServiceImplTest {

    /**
     * post / question 的列表方法签名（sort 线上值 + 过滤参数对象 + 标签命中），SQL 文本断言与反射同步用。
     * answer 的两个方法没有标签参数（回答没有自己的标签），见 ANSWER_* 常量。
     */
    private static final Class<?>[] SEARCH_SIGNATURE_WITH_TAG = {String.class, List.class, boolean.class,
            String.class, int.class, int.class, List.class, SearchFilter.class, Long.class};
    private static final Class<?>[] COUNT_SIGNATURE_WITH_TAG = {String.class, List.class, boolean.class,
            List.class, SearchFilter.class, Long.class};
    private static final Class<?>[] ANSWER_SEARCH_SIGNATURE = {String.class, List.class, boolean.class,
            String.class, int.class, int.class, List.class, SearchFilter.class};
    private static final Class<?>[] ANSWER_COUNT_SIGNATURE = {String.class, List.class, boolean.class,
            List.class, SearchFilter.class};

    /** 只匹配 {@code <when test="...">ORDER BY ...</when>}，用于校验 tag_hit 只出现在 relevance 分支 */
    private static final Pattern WHEN_ORDER_BY =
            Pattern.compile("<WHEN TEST=\"([^\"]*)\">(ORDER BY [^<]*)</WHEN>");

    private SearchMapper searchMapper;
    private UserFacade userFacade;
    private BoardService boardService;
    private TagService tagService;
    private SearchServiceImpl service;

    @BeforeEach
    void setUp() {
        searchMapper = mock(SearchMapper.class);
        userFacade = mock(UserFacade.class);
        boardService = mock(BoardService.class);
        tagService = mock(TagService.class);
        service = new SearchServiceImpl(searchMapper, userFacade, boardService, tagService);
        // 用户搜索已迁至 identity：搜索页签计数每次都会调用，默认返回空页，具体用例再覆盖
        lenient().when(userFacade.searchUsers(anyList(), any(), any(), anyString(), anyInt(), anyInt(), anyList()))
                .thenReturn(new UserSearchPage(List.of(), 0));
        lenient().when(userFacade.suggestUsers(anyString(), anyString(), anyString(), anyInt(), anyList()))
                .thenReturn(List.of());
    }

    // ===== 既有回归：清洗 / 回退 / 高亮 / 分页 / 拉黑下推（9.3 验收第 7 条：不传新参数行为不变） =====

    @Test
    void fallsBackToLikeWhenFulltextHasNoResultsAndSearchesCompleteBody() {
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countPosts(anyString(), anyList(), eq(false), anyList(), any(), isNull())).thenReturn(1);
        PostSearchRow row = row("x".repeat(8000) + " Needle at the end");
        when(searchMapper.searchPosts(anyString(), anyList(), eq(false), anyString(), eq(0), eq(10),
                anyList(), any(), isNull())).thenReturn(List.of(row));

        SearchPageResponse response = service.search("needle", "post", 1, 10, "relevance");

        assertThat(response.counts()).containsEntry("post", 1);
        assertThat(response.page().list()).singleElement().satisfies(item -> {
            assertThat(item.snippet()).contains("Needle at the end");
            assertThat(item.snippetHighlights()).isNotEmpty();
        });
        // 向后兼容：不传过滤时回显全空、sort 原样返回
        assertThat(response.filters().boardId()).isNull();
        assertThat(response.filters().solved()).isNull();
        assertThat(response.sort()).isEqualTo("relevance");
        verify(searchMapper).countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull());
        verify(searchMapper).countPosts(anyString(), anyList(), eq(false), anyList(), any(), isNull());
        verify(searchMapper, never())
                .searchPosts(anyString(), anyList(), eq(true), anyString(), anyInt(), anyInt(), anyList(), any(),
                        any());
    }

    @Test
    void fulltextCanReturnRowsWithoutLiteralMatchWithoutRetryingLike() {
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(1);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10),
                anyList(), any(), isNull())).thenReturn(List.of(row("Stemmed words match the fulltext index")));

        SearchItemResponse item = service.search("running", "post", 1, 10, "relevance")
                .page().list().get(0);

        assertThat(item.snippet()).isEqualTo("Stemmed words match the fulltext index");
        assertThat(item.snippetHighlights()).isEmpty();
        verify(searchMapper, never()).countPosts(anyString(), anyList(), eq(false), anyList(), any(), any());
        verify(searchMapper, never())
                .searchPosts(anyString(), anyList(), eq(false), anyString(), anyInt(), anyInt(), anyList(), any(),
                        any());
    }

    @Test
    void multiTermFallbackUsesCaseInsensitiveHighlights() {
        when(searchMapper.countQuestions(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countQuestions(anyString(), anyList(), eq(false), anyList(), any(), isNull())).thenReturn(1);
        QuestionSearchRow row = new QuestionSearchRow();
        row.setId(20L);
        row.setTitle("Alpha overview");
        row.setContentExcerpt("x".repeat(8000) + " ALPHA beta alphabet");
        when(searchMapper.searchQuestions(anyString(), anyList(), eq(false), anyString(), eq(0), eq(10),
                anyList(), any(), isNull())).thenReturn(List.of(row));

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
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(1);

        SearchPageResponse response = service.search("needle", "post", 2, 10, "relevance");

        assertThat(response.page().list()).isEmpty();
        verify(searchMapper, never())
                .searchPosts(anyString(), anyList(), anyBoolean(), anyString(), anyInt(), anyInt(), anyList(), any(),
                        any());
    }

    @Test
    void viewerIdLoadsBlockedRelationsAndPushesThemIntoQueries() {
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(20L, 21L));
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), eq(List.of(20L, 21L)), any(), isNull()))
                .thenReturn(0);
        when(searchMapper.countQuestions(anyString(), anyList(), eq(true), eq(List.of(20L, 21L)), any(), isNull()))
                .thenReturn(0);
        when(searchMapper.countAnswers(anyString(), anyList(), eq(true), eq(List.of(20L, 21L)), any())).thenReturn(0);
        when(userFacade.searchUsers(anyList(), anyString(), anyString(), anyString(), eq(0), eq(1), eq(List.of(20L, 21L)))).thenReturn(new UserSearchPage(List.of(), 0));

        service.search("needle", "post", 1, 10, "relevance", 7L);

        verify(userFacade).listBlockedRelationIds(7L);
        verify(userFacade).searchUsers(anyList(), anyString(), anyString(), anyString(), eq(0), eq(1), eq(List.of(20L, 21L)));
    }

    @Test
    void guestDoesNotQueryBlockedRelationsAndPassesEmptyList() {
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), eq(List.of()), any(), isNull())).thenReturn(1);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10),
                eq(List.of()), any(), isNull())).thenReturn(List.of(row("Guest visible")));

        service.search("needle", "post", 1, 10, "relevance");

        verify(userFacade, never()).listBlockedRelationIds(any());
        verify(searchMapper).searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10),
                eq(List.of()), any(), isNull());
    }

    @Test
    void suggestionsUseBlockedIdsForUsersAndTitles() {
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(20L));

        service.suggest("java", 8, 7L);

        verify(userFacade).suggestUsers(anyString(), anyString(), anyString(), anyInt(), eq(List.of(20L)));
        verify(searchMapper).suggestPostTitles(anyString(), anyString(), anyString(), anyInt(), eq(List.of(20L)));
        verify(searchMapper).suggestQuestionTitles(anyString(), anyString(), anyString(), anyInt(), eq(List.of(20L)));
    }

    // ===== 过滤条件：存在性校验 + 透传 + 回显（9.3 验收第 1 / 2 条） =====

    @Test
    void boardIdFilterValidatesExistenceReachesMapperAndEchoes() {
        when(boardService.requireById(1L)).thenReturn(mock(com.stellarloft.content.entity.Board.class));
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(3);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10), anyList(), any(),
                isNull())).thenReturn(List.of(row("spring in board 1")));

        SearchPageResponse response = service.search("spring", "post", 1, 10, "relevance", null,
                new SearchFilter(1L, null, null, null, null, null));

        ArgumentCaptor<SearchFilter> filter = ArgumentCaptor.forClass(SearchFilter.class);
        verify(searchMapper).countPosts(anyString(), anyList(), eq(true), anyList(), filter.capture(), any());
        assertThat(filter.getValue().boardId()).isEqualTo(1L);
        assertThat(filter.getValue().isEmpty()).isFalse();
        // counts.post 与过滤后的结果一致（同一组过滤条件计数 + 取列表）
        assertThat(response.counts()).containsEntry("post", 3);
        assertThat(response.filters().boardId()).isEqualTo(1L);
        assertThat(response.sort()).isEqualTo("relevance");
    }

    @Test
    void tagIdFilterValidatesExistenceReachesMapperAndEchoes() {
        when(tagService.requireById(2L)).thenReturn(mock(com.stellarloft.content.entity.Tag.class));
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(2);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10), anyList(), any(),
                isNull())).thenReturn(List.of(row("tagged")));

        SearchPageResponse response = service.search("spring", "post", 1, 10, "relevance", null,
                new SearchFilter(null, 2L, null, null, null, null));

        ArgumentCaptor<SearchFilter> filter = ArgumentCaptor.forClass(SearchFilter.class);
        verify(searchMapper).countPosts(anyString(), anyList(), eq(true), anyList(), filter.capture(), any());
        assertThat(filter.getValue().tagId()).isEqualTo(2L);
        assertThat(response.filters().tagId()).isEqualTo(2L);
        assertThat(response.counts()).containsEntry("post", 2);
    }

    @Test
    void unknownBoardIdPropagates404WithoutAnyQuery() {
        when(boardService.requireById(99L)).thenThrow(new BizException(ErrorCode.NOT_FOUND, "板块不存在"));

        assertThatThrownBy(() -> service.search("x", "post", 1, 10, "relevance", null,
                new SearchFilter(99L, null, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(searchMapper);
    }

    @Test
    void unknownTagIdPropagates404WithoutAnyQuery() {
        when(tagService.requireById(99L)).thenThrow(new BizException(ErrorCode.NOT_FOUND, "标签不存在"));

        assertThatThrownBy(() -> service.search("x", "question", 1, 10, "relevance", null,
                new SearchFilter(null, 99L, null, null, null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(searchMapper);
    }

    // ===== authorId 与查看者互黑：空页且不发出内容查询（9.3 验收第 2 条） =====

    @Test
    void blockedAuthorIdShortCircuitsContentQueriesButKeepsUserTagCounts() {
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(20L, 21L));
        when(userFacade.searchUsers(anyList(), anyString(), anyString(), anyString(), eq(0), eq(1), eq(List.of(20L, 21L)))).thenReturn(new UserSearchPage(List.of(), 4));
        when(searchMapper.countTags(anyList())).thenReturn(5);

        SearchPageResponse response = service.search("x", "post", 1, 10, "relevance", 7L,
                new SearchFilter(null, null, 20L, null, null, null));

        assertThat(response.counts()).containsEntry("post", 0).containsEntry("question", 0)
                .containsEntry("answer", 0).containsEntry("user", 4).containsEntry("tag", 5);
        assertThat(response.page().list()).isEmpty();
        assertThat(response.filters().authorId()).isEqualTo(20L);
        verify(searchMapper, never()).countPosts(anyString(), anyList(), anyBoolean(), anyList(), any(), any());
        verify(searchMapper, never()).countQuestions(anyString(), anyList(), anyBoolean(), anyList(), any(), any());
        verify(searchMapper, never()).countAnswers(anyString(), anyList(), anyBoolean(), anyList(), any());
        verify(searchMapper, never()).searchPosts(anyString(), anyList(), anyBoolean(), anyString(),
                anyInt(), anyInt(), anyList(), any(), any());
        // user / tag 计数不受内容过滤影响，照常发出（Tab 角标仍有意义）
        verify(userFacade).searchUsers(anyList(), anyString(), anyString(), anyString(), eq(0), eq(1), eq(List.of(20L, 21L)));
        verify(searchMapper).countTags(anyList());
    }

    // ===== 时间范围：自然日闭区间含 to 当天；from > to → 400（9.3 验收第 3 条） =====

    @Test
    void dateRangeConvertsToInclusiveBoundsCoveringToDay() {
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(1);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10), anyList(), any(),
                isNull())).thenReturn(List.of(row("in range")));

        // 控制器换算：from=2026-11-01 → [11-01 00:00), to=2026-11-30 → [12-01 00:00)（11-30 全天包含）
        SearchPageResponse response = service.search("xx", "post", 1, 10, "relevance", null,
                new SearchFilter(null, null, null,
                        LocalDateTime.of(2026, 11, 1, 0, 0), LocalDateTime.of(2026, 12, 1, 0, 0), null));

        ArgumentCaptor<SearchFilter> filter = ArgumentCaptor.forClass(SearchFilter.class);
        verify(searchMapper).countPosts(anyString(), anyList(), eq(true), anyList(), filter.capture(), any());
        assertThat(filter.getValue().fromInclusive()).isEqualTo(LocalDateTime.of(2026, 11, 1, 0, 0));
        assertThat(filter.getValue().toExclusive()).isEqualTo(LocalDateTime.of(2026, 12, 1, 0, 0));
        assertThat(response.filters().from()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(response.filters().to()).isEqualTo(LocalDate.of(2026, 11, 30));
    }

    @Test
    void fromAfterToIsRejected() {
        // from=2026-12-01 / to=2026-11-30 → 换算后 [12-01 00:00) >= [12-01 00:00) → 空区间 → 400
        assertThatThrownBy(() -> service.search("x", "post", 1, 10, "relevance", null,
                new SearchFilter(null, null, null,
                        LocalDateTime.of(2026, 12, 1, 0, 0), LocalDateTime.of(2026, 12, 1, 0, 0), null)))
                .isInstanceOf(BizException.class)
                .hasMessage("from 不能晚于 to")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verifyNoInteractions(searchMapper);
    }

    // ===== solved 适用矩阵（9.3 验收第 4 条） =====

    @Test
    void solvedAppliesToQuestionAndEchoes() {
        when(searchMapper.countQuestions(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(1);
        when(searchMapper.searchQuestions(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10),
                anyList(), any(), isNull())).thenReturn(List.of(new QuestionSearchRow()));

        SearchPageResponse response = service.search("xx", "question", 1, 10, "relevance", null,
                new SearchFilter(null, null, null, null, null, true));

        ArgumentCaptor<SearchFilter> filter = ArgumentCaptor.forClass(SearchFilter.class);
        verify(searchMapper).countQuestions(anyString(), anyList(), eq(true), anyList(), filter.capture(), any());
        assertThat(filter.getValue().solved()).isTrue();
        assertThat(response.filters().solved()).isTrue();
    }

    @Test
    void solvedOnPostIsRejected() {
        assertThatThrownBy(() -> service.search("x", "post", 1, 10, "relevance", null,
                new SearchFilter(null, null, null, null, null, true)))
                .isInstanceOf(BizException.class)
                .hasMessage("solved 仅适用于 question / answer")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.VALIDATION_FAILED));
        verifyNoInteractions(searchMapper);
    }

    // ===== user / tag 不支持内容过滤（9.3 验收第 6 条前半，严格口径仅分类型接口） =====

    @Test
    void contentTypeFiltersAreRejectedForUserAndTag() {
        for (String type : List.of("user", "tag")) {
            assertThatThrownBy(() -> service.search("x", type, 1, 10, "relevance", null,
                    new SearchFilter(1L, null, null, null, null, null)))
                    .as(type).isInstanceOf(BizException.class)
                    .hasMessage("user / tag 类型不支持内容过滤条件");
            assertThatThrownBy(() -> service.search("x", type, 1, 10, "relevance", null,
                    new SearchFilter(null, null, null, null, null, true)))
                    .as(type + " solved").isInstanceOf(BizException.class)
                    .hasMessage("user / tag 类型不支持内容过滤条件");
        }
        verifyNoInteractions(searchMapper);
    }

    // ===== 排序适用矩阵与透传（9.3 验收第 5 条） =====

    @Test
    void likesSortIsRejectedForQuestionUserAndTag() {
        assertThatThrownBy(() -> service.search("x", "question", 1, 10, "likes", null, SearchFilter.none()))
                .isInstanceOf(BizException.class)
                .hasMessage("问题不支持按点赞排序");
        assertThatThrownBy(() -> service.search("x", "user", 1, 10, "likes", null, SearchFilter.none()))
                .isInstanceOf(BizException.class)
                .hasMessage("user / tag 不支持按点赞排序");
        assertThatThrownBy(() -> service.search("x", "tag", 1, 10, "likes", null, SearchFilter.none()))
                .isInstanceOf(BizException.class)
                .hasMessage("user / tag 不支持按点赞排序");
        verifyNoInteractions(searchMapper);
    }

    @Test
    void hotAndLikesSortArePassedThroughToMapper() {
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(1);
        when(searchMapper.countAnswers(anyString(), anyList(), eq(true), anyList(), any())).thenReturn(1);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10), anyList(), any(),
                isNull())).thenReturn(List.of(row("post")));
        when(searchMapper.searchAnswers(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10),
                anyList(), any())).thenReturn(List.of(new AnswerSearchRow()));

        service.search("xx", "post", 1, 10, "hot", null, SearchFilter.none());
        verify(searchMapper).searchPosts(anyString(), anyList(), eq(true), eq("hot"), eq(0), eq(10), anyList(), any(),
                any());

        service.search("xx", "post", 1, 10, "likes", null, SearchFilter.none());
        verify(searchMapper).searchPosts(anyString(), anyList(), eq(true), eq("likes"), eq(0), eq(10), anyList(),
                any(), any());

        SearchPageResponse answers = service.search("xx", "answer", 1, 10, "hot", null, SearchFilter.none());
        verify(searchMapper).searchAnswers(anyString(), anyList(), eq(true), eq("hot"), eq(0), eq(10), anyList(),
                any());
        assertThat(answers.sort()).isEqualTo("hot");
    }

    // ===== 概览宽松口径（9.3 验收第 6 条后半） =====

    @Test
    void overviewAppliesFiltersLooselyWithoutStrictRejection() {
        when(boardService.requireById(1L)).thenReturn(mock(com.stellarloft.content.entity.Board.class));
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(7);
        when(searchMapper.countQuestions(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countAnswers(anyString(), anyList(), eq(true), anyList(), any())).thenReturn(0);
        when(userFacade.searchUsers(anyList(), anyString(), anyString(), anyString(), eq(0), eq(5), anyList())).thenReturn(new UserSearchPage(List.of(), 9));
        when(searchMapper.countTags(anyList())).thenReturn(11);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), anyInt(), anyList(), any(),
                isNull())).thenReturn(List.of(row("overview post")));

        // solved=true 在概览里对 post 分组自然无效（POST_FILTERS 无 solved 片段），不抛 400
        var response = service.overview("xx", 5, null,
                new SearchFilter(1L, null, null, null, null, true));

        assertThat(response.counts()).containsEntry("post", 7).containsEntry("user", 9).containsEntry("tag", 11);
        assertThat(response.filters().boardId()).isEqualTo(1L);
        assertThat(response.filters().solved()).isTrue();
        assertThat(response.groups()).hasSize(5);
    }

    @Test
    void overviewShortCircuitsContentGroupsForBlockedAuthor() {
        when(userFacade.listBlockedRelationIds(7L)).thenReturn(List.of(20L));
        when(userFacade.searchUsers(anyList(), anyString(), anyString(), anyString(), eq(0), eq(5), eq(List.of(20L)))).thenReturn(new UserSearchPage(List.of(), 2));
        when(searchMapper.countTags(anyList())).thenReturn(3);

        var response = service.overview("x", 5, 7L,
                new SearchFilter(null, null, 20L, null, null, null));

        assertThat(response.counts()).containsEntry("post", 0).containsEntry("question", 0)
                .containsEntry("answer", 0).containsEntry("user", 2).containsEntry("tag", 3);
        assertThat(response.filters().authorId()).isEqualTo(20L);
        verify(searchMapper, never()).countPosts(anyString(), anyList(), anyBoolean(), anyList(), any(), any());
        verify(searchMapper, never()).countQuestions(anyString(), anyList(), anyBoolean(), anyList(), any(), any());
        verify(searchMapper, never()).countAnswers(anyString(), anyList(), anyBoolean(), anyList(), any());
        verify(userFacade).searchUsers(anyList(), anyString(), anyString(), anyString(), eq(0), eq(5), eq(List.of(20L)));
    }

    // ===== SQL 文本断言（9.2 策略 2；SearchMapper 签名变更时这里的参数表必须同步） =====

    @Test
    void contentProjectionsSelectFullMarkdownWithoutTruncation() throws Exception {
        for (String methodName : List.of("searchPosts", "searchQuestions", "searchAnswers")) {
            String sql = sqlOf(methodName, searchSignature(methodName));

            assertThat(sql).contains("CONTENT_MD AS CONTENT_EXCERPT").doesNotContain("LEFT(", "SUBSTRING(");
        }
    }

    @Test
    void searchMapperSqlKeepsReadInvariantsWithFiltersAndWhitelistSorting() throws Exception {
        // 6 个内容方法：禁 ${}；deleted / status 门保留；搜索排序不得混入 is_pinned
        for (String methodName : List.of("countPosts", "searchPosts", "countQuestions", "searchQuestions",
                "countAnswers", "searchAnswers")) {
            String sql = sqlOf(methodName, methodName.startsWith("count")
                    ? countSignature(methodName) : searchSignature(methodName));

            assertThat(sql).as(methodName).doesNotContain("${");
            assertThat(sql).as(methodName).contains("DELETED = 0");
            assertThat(sql).as(methodName).contains("STATUS = 'PUBLISHED'");
            assertThat(sql).as(methodName).doesNotContain("IS_PINNED");
        }
        // 回答没有自己的标签：不接收 matchedTagId，SQL 里也不得出现标签命中分支（设计文档 6.1）
        for (String methodName : List.of("countAnswers", "searchAnswers")) {
            assertThat(sqlOf(methodName, methodName.startsWith("count")
                    ? ANSWER_COUNT_SIGNATURE : ANSWER_SEARCH_SIGNATURE))
                    .as(methodName).doesNotContain("MATCHEDTAGID", "TAG_HIT");
        }
        // user / tag 列表方法：不接收过滤对象（#{F. 前缀不得出现）；searchTags 无 blockedIds 参数
        String tagSearchSql = sqlOf("searchTags", String.class, String.class, List.class, String.class,
                int.class, int.class);
        assertThat(tagSearchSql).doesNotContain("${", "#{F.", "IS_PINNED");
        // 标签治理：页签与联想只取启用标签，并支持别名命中（名称命中 OR 别名 EXISTS）
        assertThat(tagSearchSql).contains("T.IS_ACTIVE = 1", "T_TAG_ALIAS");
        assertThat(sqlOf("countTags", List.class)).contains("T.IS_ACTIVE = 1", "T_TAG_ALIAS").doesNotContain("${");
        assertThat(sqlOf("suggestTags", String.class, String.class, String.class, int.class))
                .contains("T.IS_ACTIVE = 1", "T_TAG_ALIAS").doesNotContain("${");
        // 页签的多词语义：OR EXISTS 必须在 <foreach> 内部（词内 name/alias 为 OR、词间 AND）。
        // 写在循环外时 MyBatis 只把最后一个词绑给别名分支，既漏掉「词 1 名称 + 词 2 别名」的标签，
        // 又让 OR 越过词间 AND；H2 用例守语义，这条守写法（文本层回归）。
        for (String methodName : List.of("countTags", "searchTags")) {
            String sql = methodName.equals("countTags")
                    ? sqlOf("countTags", List.class)
                    : sqlOf("searchTags", String.class, String.class, List.class, String.class,
                            int.class, int.class);
            String marker = "(T.NAME LIKE #{PATTERN}";
            int markerPosition = sql.indexOf(marker);
            assertThat(markerPosition).as(methodName + " 缺少「词内 name/alias 为 OR」的括号分组").isGreaterThan(0);
            assertThat(sql.substring(markerPosition, Math.min(sql.length(), markerPosition + 200)))
                    .as(methodName + " 的 OR EXISTS 必须紧跟在同一对括号内，不能被 <foreach> 甩到循环外")
                    .contains("OR EXISTS (SELECT 1 FROM T_TAG_ALIAS");
        }
        // MATCH 列组合必须与 V10 索引逐字一致（MySQL 1191）
        for (String methodName : List.of("countPosts", "searchPosts")) {
            assertThat(sqlOf(methodName, methodName.startsWith("count")
                    ? countSignature(methodName) : searchSignature(methodName)))
                    .as(methodName).contains("MATCH(P.TITLE, P.CONTENT_MD)");
        }
        for (String methodName : List.of("countQuestions", "searchQuestions")) {
            assertThat(sqlOf(methodName, methodName.startsWith("count")
                    ? countSignature(methodName) : searchSignature(methodName)))
                    .as(methodName).contains("MATCH(QN.TITLE, QN.CONTENT_MD)");
        }
        for (String methodName : List.of("countAnswers", "searchAnswers")) {
            assertThat(sqlOf(methodName, methodName.startsWith("count")
                    ? ANSWER_COUNT_SIGNATURE : ANSWER_SEARCH_SIGNATURE))
                    .as(methodName).contains("MATCH(A.CONTENT_MD)");
        }
        // 排序白名单：hot / likes 分支只出现在有对应列的类型上
        assertThat(sqlOf("searchPosts", SEARCH_SIGNATURE_WITH_TAG))
                .contains("P.HOT_SCORE DESC", "P.LIKE_COUNT DESC");
        assertThat(sqlOf("searchQuestions", SEARCH_SIGNATURE_WITH_TAG))
                .contains("QN.HOT_SCORE DESC").doesNotContain("LIKE_COUNT");
        assertThat(sqlOf("searchAnswers", ANSWER_SEARCH_SIGNATURE))
                .contains("A.IS_ACCEPTED DESC", "A.UPVOTE_COUNT DESC");
        assertThat(sqlOf("searchTags", String.class, String.class, List.class, String.class,
                int.class, int.class)).contains("(T.POST_COUNT + T.QUESTION_COUNT) DESC, T.ID DESC");
    }

    // ===== 模块 C 红线 1：文本条件与标签 OR 必须被同一对括号包住（6.2 / 8. 影响清单） =====

    @Test
    void tagOrExistsIsWrappedInTheSameParenthesesAsTheTextCondition() throws Exception {
        for (String methodName : List.of("countPosts", "searchPosts", "countQuestions", "searchQuestions")) {
            String sql = sqlOf(methodName, methodName.startsWith("count")
                    ? countSignature(methodName) : searchSignature(methodName));
            String marker = methodName.endsWith("Posts")
                    ? "OR EXISTS (SELECT 1 FROM T_POST_TAG MPT"
                    : "OR EXISTS (SELECT 1 FROM T_QUESTION_TAG MQT";

            int orPosition = sql.indexOf(marker);
            assertThat(orPosition).as(methodName + " 缺少标签命中分支").isGreaterThan(0);

            int open = enclosingOpenParen(sql, orPosition);
            assertThat(open).as(methodName + " 找不到配对的外层括号").isGreaterThan(0);

            // 括号内同时有文本条件与标签分支
            assertThat(sql.substring(open, orPosition)).as(methodName).containsAnyOf("MATCH(", "LIKE");
            // 括号必须紧跟在 AND 之后：这样 OR 才只能与文本条件并列，不会越过可见性门
            assertThat(sql.substring(0, open).trim()).as(methodName).endsWith("AND");
            // 四道可见性门都在这对括号之前
            assertThat(sql.substring(0, open)).as(methodName).contains("DELETED = 0", "STATUS = 'PUBLISHED'",
                    "NOT EXISTS (SELECT 1 FROM T_CONTENT_USER_PROJECTION AU");
        }
    }

    // ===== 模块 C 红线 2：tag_hit 只影响 relevance，且不改变可见性 =====

    @Test
    void tagHitOnlyAffectsRelevanceOrdering() throws Exception {
        for (String methodName : List.of("searchPosts", "searchQuestions")) {
            String sql = sqlOf(methodName, SEARCH_SIGNATURE_WITH_TAG);
            Matcher matcher = WHEN_ORDER_BY.matcher(sql);
            int tagHitClauses = 0;
            while (matcher.find()) {
                String condition = matcher.group(1);
                String orderBy = matcher.group(2);
                if (!orderBy.contains("TAG_HIT")) {
                    continue;
                }
                tagHitClauses++;
                assertThat(condition).as(methodName).contains("MATCHEDTAGID != NULL");
                // hot / likes / latest 排序不得被 tag_hit 影响
                assertThat(orderBy).as(methodName).doesNotContain("HOT_SCORE", "LIKE_COUNT");
                assertThat(orderBy).as(methodName)
                        .containsAnyOf("SCORE DESC", "PUBLISHED_AT DESC", "CREATED_AT DESC");
            }
            assertThat(tagHitClauses).as(methodName + " 应有两个 tag_hit 排序分支（全文 / LIKE）").isEqualTo(2);
            // tag_hit 列只在命中标签时投影
            assertThat(sql).contains("AS TAG_HIT");
        }
    }

    private static String sqlOf(String methodName, Class<?>... parameterTypes) throws Exception {
        Method method = SearchMapper.class.getMethod(methodName, parameterTypes);
        return String.join("\n", method.getAnnotation(Select.class).value()).toUpperCase(Locale.ROOT);
    }

    private static Class<?>[] searchSignature(String methodName) {
        return methodName.equals("searchPosts") || methodName.equals("searchQuestions")
                ? SEARCH_SIGNATURE_WITH_TAG : ANSWER_SEARCH_SIGNATURE;
    }

    private static Class<?>[] countSignature(String methodName) {
        return methodName.equals("countPosts") || methodName.equals("countQuestions")
                ? COUNT_SIGNATURE_WITH_TAG : ANSWER_COUNT_SIGNATURE;
    }

    /** 从 position 向前找与它配对的未闭合左括号（跳过内部成对括号） */
    private static int enclosingOpenParen(String sql, int position) {
        int depth = 0;
        for (int i = position - 1; i >= 0; i--) {
            char ch = sql.charAt(i);
            if (ch == ')') {
                depth++;
            } else if (ch == '(') {
                if (depth == 0) {
                    return i;
                }
                depth--;
            }
        }
        return -1;
    }

    // ===== 标签治理：别名命中返回规范标签并带「别名：xxx」（9.3 Phase 2 验收第 6 条） =====

    @Test
    void tagTabMarksAliasHitsWithAliasSnippet() {
        when(searchMapper.countTags(anyList())).thenReturn(1);
        TagRow viaAlias = new TagRow();
        viaAlias.setId(7L);
        viaAlias.setName("JavaScript");
        viaAlias.setAlias("js");
        when(searchMapper.searchTags(anyString(), anyString(), anyList(), anyString(), eq(0), eq(10)))
                .thenReturn(List.of(viaAlias));

        SearchItemResponse item = service.search("js", "tag", 1, 10, "relevance").page().list().get(0);

        assertThat(item.id()).isEqualTo(7L);
        assertThat(item.title()).isEqualTo("JavaScript");
        assertThat(item.snippet()).isEqualTo("别名：js");
    }

    @Test
    void tagTabWithoutAliasKeepsEmptySnippet() {
        when(searchMapper.countTags(anyList())).thenReturn(1);
        TagRow direct = new TagRow();
        direct.setId(8L);
        direct.setName("JavaScript");
        when(searchMapper.searchTags(anyString(), anyString(), anyList(), anyString(), eq(0), eq(10)))
                .thenReturn(List.of(direct));

        SearchItemResponse item = service.search("JavaScript", "tag", 1, 10, "relevance").page().list().get(0);

        assertThat(item.snippet()).isNull();
    }

    @Test
    void tagSuggestionShowsAliasPrefixWhenMatchedThroughAlias() {
        TagRow viaAlias = new TagRow();
        viaAlias.setId(7L);
        viaAlias.setName("JavaScript");
        viaAlias.setPostCount(3);
        viaAlias.setQuestionCount(1);
        viaAlias.setAlias("js");
        when(searchMapper.suggestTags(anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(List.of(viaAlias));

        var suggestion = service.suggest("js", 8, null).stream()
                .filter(item -> "tag".equals(item.type())).findFirst().orElseThrow();

        assertThat(suggestion.subtitle()).isEqualTo("别名：js · 4 内容");
        // 高亮作用于规范标签名，而不是别名
        assertThat(suggestion.text()).isEqualTo("JavaScript");
    }

    // ===== 模块 C：搜索按标签匹配内容（9.3 Phase 3 验收） =====

    @Test
    void exactQueryResolvesActiveTagAndMarksMatchedByTag() {
        // 帖子打了标签「C++」但正文没有 C++：纯文本 0，标签命中 1（9.3 第 1 条）
        when(searchMapper.selectActiveTagIdsByExactMatch("C++")).thenReturn(List.of(200L));
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countPosts(anyString(), anyList(), eq(false), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countPosts(anyString(), anyList(), eq(false), anyList(), any(), eq(200L))).thenReturn(1);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(false), eq("relevance"), eq(0), eq(10),
                anyList(), any(), eq(200L))).thenReturn(List.of(row(10L, "cpp without literal")));
        when(searchMapper.selectTagsByPostIds(List.of(10L))).thenReturn(List.of(tagRow(10L, 200L, "C++")));

        SearchPageResponse response = service.search("C++", "post", 1, 10, "relevance");

        assertThat(response.counts()).containsEntry("post", 1);
        SearchItemResponse item = response.page().list().get(0);
        assertThat(item.matchedByTag()).isTrue();
        assertThat(item.tags()).extracting(SearchTagBrief::id, SearchTagBrief::name)
                .containsExactly(tuple(200L, "C++"));
    }

    @Test
    void fallbackDecisionUsesTextOnlyCounts() {
        // 6.3：全文为 0 时必须回退 LIKE，且回退判定不能看「文本 OR 标签」的计数
        when(searchMapper.selectActiveTagIdsByExactMatch("C++")).thenReturn(List.of(200L));
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countPosts(anyString(), anyList(), eq(false), anyList(), any(), isNull())).thenReturn(1);
        when(searchMapper.countPosts(anyString(), anyList(), eq(false), anyList(), any(), eq(200L))).thenReturn(2);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(false), eq("relevance"), eq(0), eq(10),
                anyList(), any(), eq(200L))).thenReturn(List.of(row(10L, "text hit")));

        SearchPageResponse response = service.search("C++", "post", 1, 10, "relevance");

        // 纯文本计数各一次：fulltext 与回退 LIKE
        verify(searchMapper).countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull());
        verify(searchMapper).countPosts(anyString(), anyList(), eq(false), anyList(), any(), isNull());
        // 标签参与计数只在回退判定之后、且用回退后的 fulltext=false
        verify(searchMapper).countPosts(anyString(), anyList(), eq(false), anyList(), any(), eq(200L));
        verify(searchMapper, never()).countPosts(anyString(), anyList(), eq(true), anyList(), any(), eq(200L));
        // 列表也走 LIKE 分支（否则正文命中 C++ 但没打标签的帖子会被漏掉）
        verify(searchMapper).searchPosts(anyString(), anyList(), eq(false), anyString(), eq(0), eq(10),
                anyList(), any(), eq(200L));
        assertThat(response.counts()).containsEntry("post", 2);
    }

    @Test
    void tagCountRunsEvenWhenTextAlreadyMatched() {
        // 纯文本已 >0 时也必须再算一次「文本 OR 标签」，否则 counts 与列表口径不一致
        when(searchMapper.selectActiveTagIdsByExactMatch("Spring")).thenReturn(List.of(300L));
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(1);
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), eq(300L))).thenReturn(2);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10), anyList(), any(),
                eq(300L))).thenReturn(List.of(row(10L, "spring")));

        SearchPageResponse response = service.search("Spring", "post", 1, 10, "relevance");

        verify(searchMapper).countPosts(anyString(), anyList(), eq(true), anyList(), any(), eq(300L));
        assertThat(response.counts()).containsEntry("post", 2);
    }

    @Test
    void textOnlySearchKeepsEmptyTagMatchButStillLoadsTags() {
        // 普通词：没有标签命中（matchedTagId=null），结果仍要带自己的标签
        when(searchMapper.selectActiveTagIdsByExactMatch(anyString())).thenReturn(List.of());
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(1);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10), anyList(), any(),
                isNull())).thenReturn(List.of(row(10L, "plain")));
        when(searchMapper.selectTagsByPostIds(List.of(10L))).thenReturn(List.of(tagRow(10L, 7L, "Java")));

        SearchItemResponse item = service.search("plain", "post", 1, 10, "relevance").page().list().get(0);

        assertThat(item.matchedByTag()).isFalse();
        assertThat(item.tags()).extracting(SearchTagBrief::name).containsExactly("Java");
    }

    @Test
    void tagsAreLoadedOncePerPageForPosts() {
        // 9.3 第 5 条：一页一次批量加载，禁止 N+1
        when(searchMapper.selectActiveTagIdsByExactMatch(anyString())).thenReturn(List.of());
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(3);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10), anyList(), any(),
                isNull())).thenReturn(List.of(row(10L, "a"), row(11L, "b"), row(12L, "c")));
        when(searchMapper.selectTagsByPostIds(List.of(10L, 11L, 12L)))
                .thenReturn(List.of(tagRow(10L, 7L, "Java"), tagRow(11L, 8L, "Go")));

        List<SearchItemResponse> items = service.search("xx", "post", 1, 10, "relevance").page().list();

        assertThat(items).hasSize(3);
        assertThat(items.get(0).tags()).extracting(SearchTagBrief::name).containsExactly("Java");
        assertThat(items.get(1).tags()).extracting(SearchTagBrief::name).containsExactly("Go");
        assertThat(items.get(2).tags()).isEmpty();
        verify(searchMapper, times(1)).selectTagsByPostIds(List.of(10L, 11L, 12L));
        verify(searchMapper, never()).selectTagsByQuestionIds(anyList());
    }

    @Test
    void questionResultsCarryTagsAndMatchedFlag() {
        when(searchMapper.selectActiveTagIdsByExactMatch("C++")).thenReturn(List.of(200L));
        when(searchMapper.countQuestions(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countQuestions(anyString(), anyList(), eq(false), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countQuestions(anyString(), anyList(), eq(false), anyList(), any(), eq(200L))).thenReturn(1);
        QuestionSearchRow row = new QuestionSearchRow();
        row.setId(30L);
        row.setTitle("cpp question");
        row.setContentExcerpt("body");
        when(searchMapper.searchQuestions(anyString(), anyList(), eq(false), eq("relevance"), eq(0), eq(10),
                anyList(), any(), eq(200L))).thenReturn(List.of(row));
        when(searchMapper.selectTagsByQuestionIds(List.of(30L))).thenReturn(List.of(tagRow(30L, 200L, "C++")));

        SearchItemResponse item = service.search("C++", "question", 1, 10, "relevance").page().list().get(0);

        assertThat(item.matchedByTag()).isTrue();
        assertThat(item.tags()).extracting(SearchTagBrief::id).containsExactly(200L);
        verify(searchMapper, never()).selectTagsByPostIds(anyList());
    }

    @Test
    void emptyPageSkipsTagBatchLoad() {
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(1);

        List<SearchItemResponse> items = service.search("xx", "post", 2, 10, "relevance").page().list();

        assertThat(items).isEmpty();
        verify(searchMapper, never()).selectTagsByPostIds(anyList());
        verify(searchMapper, never()).searchPosts(anyString(), anyList(), anyBoolean(), anyString(), anyInt(),
                anyInt(), anyList(), any(), any());
    }

    @Test
    void answerUserAndTagItemsHaveNoTagsAndNoTagMatch() {
        // 标签命中存在，但回答 / 用户 / 标签条目不参与（回答没有自己的标签）
        when(searchMapper.selectActiveTagIdsByExactMatch(anyString())).thenReturn(List.of(200L));
        when(searchMapper.countAnswers(anyString(), anyList(), eq(true), anyList(), any())).thenReturn(1);
        when(searchMapper.searchAnswers(anyString(), anyList(), eq(true), anyString(), eq(0), eq(10), anyList(), any()))
                .thenReturn(List.of(new AnswerSearchRow()));

        SearchItemResponse answer = service.search("C++", "answer", 1, 10, "relevance").page().list().get(0);
        assertThat(answer.tags()).isEmpty();
        assertThat(answer.matchedByTag()).isFalse();

        when(userFacade.searchUsers(anyList(), isNull(), isNull(), anyString(), eq(0), eq(1), anyList())).thenReturn(new UserSearchPage(List.of(), 1));
        UserSearchItem userRow = new UserSearchItem(9L, "alice", null, null, "USER", null, null);
        when(userFacade.searchUsers(anyList(), anyString(), anyString(), anyString(), eq(0), eq(10), anyList()))
                .thenReturn(new UserSearchPage(List.of(userRow), 1));

        SearchItemResponse user = service.search("C++", "user", 1, 10, "relevance").page().list().get(0);
        assertThat(user.tags()).isEmpty();
        assertThat(user.matchedByTag()).isFalse();

        verify(searchMapper, never()).selectTagsByPostIds(anyList());
        verify(searchMapper, never()).selectTagsByQuestionIds(anyList());
    }

    @Test
    void overviewMarksTagHitsInPostGroup() {
        when(searchMapper.selectActiveTagIdsByExactMatch("C++")).thenReturn(List.of(200L));
        when(searchMapper.countPosts(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countPosts(anyString(), anyList(), eq(false), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countPosts(anyString(), anyList(), eq(false), anyList(), any(), eq(200L))).thenReturn(1);
        when(searchMapper.countQuestions(anyString(), anyList(), anyBoolean(), anyList(), any(), any())).thenReturn(0);
        when(searchMapper.countAnswers(anyString(), anyList(), anyBoolean(), anyList(), any())).thenReturn(0);
        when(userFacade.searchUsers(anyList(), isNull(), isNull(), anyString(), eq(0), eq(1), anyList())).thenReturn(new UserSearchPage(List.of(), 0));
        when(searchMapper.countTags(anyList())).thenReturn(0);
        when(searchMapper.searchPosts(anyString(), anyList(), eq(false), anyString(), eq(0), anyInt(), anyList(), any(),
                eq(200L))).thenReturn(List.of(row(10L, "cpp post")));
        when(searchMapper.selectTagsByPostIds(List.of(10L))).thenReturn(List.of(tagRow(10L, 200L, "C++")));

        var response = service.overview("C++", 5, null, SearchFilter.none());

        var postGroup = response.groups().stream()
                .filter(group -> "post".equals(group.type())).findFirst().orElseThrow();
        assertThat(postGroup.total()).isEqualTo(1);
        assertThat(postGroup.items().get(0).matchedByTag()).isTrue();
    }

    @Test
    void tagMatchAlsoAppliesToQuestionCountsInOtherTabs() {
        // 请求 tag 页签时，post / question 的角标也必须包含标签命中，否则切页签后数量对不上
        when(searchMapper.selectActiveTagIdsByExactMatch("C++")).thenReturn(List.of(200L));
        when(searchMapper.countQuestions(anyString(), anyList(), eq(true), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countQuestions(anyString(), anyList(), eq(false), anyList(), any(), isNull())).thenReturn(0);
        when(searchMapper.countQuestions(anyString(), anyList(), eq(false), anyList(), any(), eq(200L))).thenReturn(1);
        when(searchMapper.countTags(anyList())).thenReturn(1);
        TagRow tagRow = new TagRow();
        tagRow.setId(200L);
        tagRow.setName("C++");
        when(searchMapper.searchTags(anyString(), anyString(), anyList(), anyString(), eq(0), eq(10)))
                .thenReturn(List.of(tagRow));

        SearchPageResponse response = service.search("C++", "tag", 1, 10, "relevance");

        assertThat(response.counts()).containsEntry("question", 1);
        assertThat(response.page().list()).hasSize(1);
        verify(searchMapper, never()).selectTagsByPostIds(anyList());
    }

    // ===== 构造辅助 =====

    private static PostSearchRow row(String content) {
        return row(10L, content);
    }

    private static PostSearchRow row(Long id, String content) {
        PostSearchRow row = new PostSearchRow();
        row.setId(id);
        row.setTitle("A title");
        row.setContentExcerpt(content);
        return row;
    }

    private static SearchTagRow tagRow(Long contentId, Long tagId, String name) {
        SearchTagRow row = new SearchTagRow();
        row.setContentId(contentId);
        row.setTagId(tagId);
        row.setTagName(name);
        return row;
    }
}

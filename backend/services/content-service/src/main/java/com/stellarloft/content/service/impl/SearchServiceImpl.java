package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.SearchBoardBrief;
import com.stellarloft.content.vo.SearchGroupResponse;
import com.stellarloft.content.vo.SearchHighlight;
import com.stellarloft.content.vo.SearchItemResponse;
import com.stellarloft.content.vo.SearchOverviewResponse;
import com.stellarloft.content.vo.SearchPageResponse;
import com.stellarloft.content.vo.SearchStats;
import com.stellarloft.content.vo.SearchSuggestionResponse;
import com.stellarloft.content.map.SearchMapper;
import com.stellarloft.content.support.AnswerSearchRow;
import com.stellarloft.content.support.PostSearchRow;
import com.stellarloft.content.support.QuestionSearchRow;
import com.stellarloft.content.support.TagSearchRow;
import com.stellarloft.content.support.TagSuggestRow;
import com.stellarloft.content.support.TitleSuggestRow;
import com.stellarloft.content.support.UserSearchRow;
import com.stellarloft.content.support.UserSuggestRow;
import com.stellarloft.content.service.SearchService;
import com.stellarloft.content.domain.service.SearchQueryNormalizer;
import com.stellarloft.content.domain.service.SearchSnippet;
import com.stellarloft.content.domain.service.SearchType;
import com.stellarloft.identity.api.UserBrief;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 搜索服务实现：统一清洗 → 逐类型计数 → 取列表 → 生成摘要与高亮。
 *
 * <p>日志只记录类型 / 数量 / 是否全文，禁止打印搜索词、术语、摘要、标题与用户名。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SearchServiceImpl implements SearchService {

    private static final String SORT_LATEST = "latest";
    private static final String SORT_RELEVANCE = "relevance";
    private static final int MAX_LIMIT = 10;
    private static final int SUGGEST_TAGS = 3;
    private static final int SUGGEST_USERS = 3;
    private static final int SUGGEST_TITLES = 2;

    private final SearchMapper searchMapper;

    @Override
    @Transactional(readOnly = true)
    public SearchOverviewResponse overview(String query, int limit) {
        String normalized = requireQuery(query);
        List<String> terms = SearchQueryNormalizer.terms(normalized);
        String booleanQuery = SearchQueryNormalizer.booleanQuery(terms);
        List<String> patterns = SearchQueryNormalizer.containsPatterns(terms);
        int effectiveLimit = clampLimit(limit);

        Map<SearchType, TypeQuery> plan = new EnumMap<>(SearchType.class);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (SearchType type : SearchType.values()) {
            TypeQuery typeQuery = countType(type, terms, booleanQuery, patterns);
            plan.put(type, typeQuery);
            counts.put(type.wire(), typeQuery.total());
        }

        List<SearchGroupResponse> groups = new ArrayList<>(SearchType.values().length);
        for (SearchType type : SearchType.values()) {
            TypeQuery typeQuery = plan.get(type);
            List<SearchItemResponse> items = typeQuery.total() == 0
                    ? List.of()
                    : items(type, terms, booleanQuery, patterns, typeQuery.fulltext(), false, 0, effectiveLimit);
            groups.add(new SearchGroupResponse(type.wire(), typeQuery.total(), items));
        }
        log.debug("搜索完成: mode=overview, types={}, limit={}", groups.size(), effectiveLimit);
        return new SearchOverviewResponse(normalized, counts, groups);
    }

    @Override
    @Transactional(readOnly = true)
    public SearchPageResponse search(String query, String type, int page, int pageSize, String sort) {
        String normalized = requireQuery(query);
        SearchType searchType = SearchType.fromWire(type);
        boolean latest = parseSort(sort);
        List<String> terms = SearchQueryNormalizer.terms(normalized);
        String booleanQuery = SearchQueryNormalizer.booleanQuery(terms);
        List<String> patterns = SearchQueryNormalizer.containsPatterns(terms);

        Map<SearchType, TypeQuery> plan = new EnumMap<>(SearchType.class);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (SearchType each : SearchType.values()) {
            TypeQuery typeQuery = countType(each, terms, booleanQuery, patterns);
            plan.put(each, typeQuery);
            counts.put(each.wire(), typeQuery.total());
        }

        TypeQuery current = plan.get(searchType);
        long offsetLong = (long) (page - 1) * pageSize;
        List<SearchItemResponse> list;
        if (current.total() == 0 || offsetLong >= current.total() || offsetLong > Integer.MAX_VALUE) {
            list = List.of();
        } else {
            list = items(searchType, terms, booleanQuery, patterns, current.fulltext(), latest,
                    (int) offsetLong, pageSize);
        }
        log.debug("搜索完成: type={}, total={}, fulltext={}", searchType.wire(), current.total(), current.fulltext());
        return new SearchPageResponse(normalized, searchType.wire(), counts,
                new PageResult<>(list, current.total(), page, pageSize));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SearchSuggestionResponse> suggest(String query, int limit) {
        String normalized = requireQuery(query);
        List<String> terms = SearchQueryNormalizer.terms(normalized);
        String q = SearchQueryNormalizer.joined(terms);
        String prefix = SearchQueryNormalizer.prefixPattern(q);
        String pattern = SearchQueryNormalizer.containsPattern(q);
        int effectiveLimit = clampLimit(limit);

        List<SearchSuggestionResponse> all = new ArrayList<>();
        for (TagSuggestRow row : searchMapper.suggestTags(q, prefix, pattern,
                Math.min(SUGGEST_TAGS, effectiveLimit))) {
            all.add(new SearchSuggestionResponse(SearchType.TAG.wire(), row.getId(), row.getName(),
                    "标签 · " + (safeInt(row.getPostCount()) + safeInt(row.getQuestionCount())) + " 内容",
                    highlights(row.getName(), terms)));
        }
        for (UserSuggestRow row : searchMapper.suggestUsers(q, prefix, pattern,
                Math.min(SUGGEST_USERS, effectiveLimit))) {
            String text = row.getNickname() == null || row.getNickname().isBlank()
                    ? row.getUsername() : row.getNickname();
            all.add(new SearchSuggestionResponse(SearchType.USER.wire(), row.getId(), text,
                    "@" + row.getUsername(), highlights(text, terms)));
        }
        for (TitleSuggestRow row : searchMapper.suggestPostTitles(q, prefix, pattern,
                Math.min(SUGGEST_TITLES, effectiveLimit))) {
            all.add(new SearchSuggestionResponse(SearchType.POST.wire(), row.getId(), row.getTitle(),
                    "帖子", highlights(row.getTitle(), terms)));
        }
        for (TitleSuggestRow row : searchMapper.suggestQuestionTitles(q, prefix, pattern,
                Math.min(SUGGEST_TITLES, effectiveLimit))) {
            all.add(new SearchSuggestionResponse(SearchType.QUESTION.wire(), row.getId(), row.getTitle(),
                    "问题", highlights(row.getTitle(), terms)));
        }
        List<SearchSuggestionResponse> result = all.size() > effectiveLimit
                ? List.copyOf(all.subList(0, effectiveLimit)) : List.copyOf(all);
        log.debug("搜索完成: mode=suggest, size={}", result.size());
        return result;
    }

    private String requireQuery(String raw) {
        String normalized = SearchQueryNormalizer.normalize(raw);
        if (normalized.isEmpty() || SearchQueryNormalizer.terms(normalized).isEmpty()) {
            // 只输入引号 / 空白等清洗后没有术语的查询也要拒绝，否则 <foreach> 会生成空 SQL
            throw new BizException(ErrorCode.VALIDATION_FAILED, "搜索词不能为空");
        }
        return normalized;
    }

    private boolean parseSort(String sort) {
        if (SORT_LATEST.equals(sort)) {
            return true;
        }
        if (SORT_RELEVANCE.equals(sort)) {
            return false;
        }
        throw new BizException(ErrorCode.VALIDATION_FAILED, "sort 仅支持 relevance / latest");
    }

    private int clampLimit(int limit) {
        return Math.max(1, Math.min(limit, MAX_LIMIT));
    }

    private TypeQuery countType(SearchType type, List<String> terms, String booleanQuery,
                                List<String> patterns) {
        if (type == SearchType.USER) {
            return new TypeQuery(false, searchMapper.countUsers(patterns));
        }
        if (type == SearchType.TAG) {
            return new TypeQuery(false, searchMapper.countTags(patterns));
        }
        boolean fulltext = SearchQueryNormalizer.fullTextEligible(terms);
        int total = countContent(type, booleanQuery, patterns, fulltext);
        if (fulltext && total == 0) {
            // C++ / C# / 纯符号 / 停用词等：全文 0 结果时用 LIKE 再确认一次
            fulltext = false;
            total = countContent(type, booleanQuery, patterns, false);
        }
        return new TypeQuery(fulltext, total);
    }

    private int countContent(SearchType type, String booleanQuery, List<String> patterns,
                             boolean fulltext) {
        return switch (type) {
            case POST -> searchMapper.countPosts(booleanQuery, patterns, fulltext);
            case QUESTION -> searchMapper.countQuestions(booleanQuery, patterns, fulltext);
            case ANSWER -> searchMapper.countAnswers(booleanQuery, patterns, fulltext);
            default -> throw new IllegalStateException("非内容类型: " + type);
        };
    }

    private List<SearchItemResponse> items(SearchType type, List<String> terms, String booleanQuery,
                                           List<String> patterns, boolean fulltext, boolean latest,
                                           int offset, int limit) {
        return switch (type) {
            case POST -> searchMapper.searchPosts(booleanQuery, patterns, fulltext, latest, offset, limit)
                    .stream().map(row -> toPostItem(row, terms)).toList();
            case QUESTION -> searchMapper.searchQuestions(booleanQuery, patterns, fulltext, latest, offset, limit)
                    .stream().map(row -> toQuestionItem(row, terms)).toList();
            case ANSWER -> searchMapper.searchAnswers(booleanQuery, patterns, fulltext, latest, offset, limit)
                    .stream().map(row -> toAnswerItem(row, terms)).toList();
            case USER -> searchMapper.searchUsers(SearchQueryNormalizer.joined(terms),
                            SearchQueryNormalizer.prefixPattern(SearchQueryNormalizer.joined(terms)),
                            patterns, latest, offset, limit)
                    .stream().map(this::toUserItem).toList();
            case TAG -> searchMapper.searchTags(SearchQueryNormalizer.joined(terms),
                            SearchQueryNormalizer.prefixPattern(SearchQueryNormalizer.joined(terms)),
                            patterns, latest, offset, limit)
                    .stream().map(row -> toTagItem(row, terms)).toList();
        };
    }

    private SearchItemResponse toPostItem(PostSearchRow row, List<String> terms) {
        SearchSnippet.Snippet snippet = SearchSnippet.of(row.getContentExcerpt(), terms);
        return new SearchItemResponse(
                SearchType.POST.wire(), row.getId(), row.getTitle(), snippet.text(),
                highlights(row.getTitle(), terms), toHighlights(snippet.highlights()),
                author(row.getAuthorId(), row.getAuthorUsername(), row.getAuthorNickname(),
                        row.getAuthorAvatarUrl(), row.getAuthorRole()),
                board(row.getBoardId(), row.getBoardName()),
                null, null, null,
                new SearchStats(row.getViewCount(), row.getLikeCount(), row.getCommentCount(), null, null),
                null, row.getPublishedAt());
    }

    private SearchItemResponse toQuestionItem(QuestionSearchRow row, List<String> terms) {
        SearchSnippet.Snippet snippet = SearchSnippet.of(row.getContentExcerpt(), terms);
        return new SearchItemResponse(
                SearchType.QUESTION.wire(), row.getId(), row.getTitle(), snippet.text(),
                highlights(row.getTitle(), terms), toHighlights(snippet.highlights()),
                author(row.getAuthorId(), row.getAuthorUsername(), row.getAuthorNickname(),
                        row.getAuthorAvatarUrl(), row.getAuthorRole()),
                board(row.getBoardId(), row.getBoardName()),
                null, row.getAnswerCount(), row.getAcceptedAnswerId() != null,
                new SearchStats(row.getViewCount(), null, null, null, null),
                null, row.getCreatedAt());
    }

    private SearchItemResponse toAnswerItem(AnswerSearchRow row, List<String> terms) {
        SearchSnippet.Snippet snippet = SearchSnippet.of(row.getContentExcerpt(), terms);
        return new SearchItemResponse(
                SearchType.ANSWER.wire(), row.getId(), row.getQuestionTitle(), snippet.text(),
                highlights(row.getQuestionTitle(), terms), toHighlights(snippet.highlights()),
                author(row.getAuthorId(), row.getAuthorUsername(), row.getAuthorNickname(),
                        row.getAuthorAvatarUrl(), row.getAuthorRole()),
                null, row.getQuestionId(), null, null, null, null, row.getCreatedAt());
    }

    private SearchItemResponse toUserItem(UserSearchRow row) {
        return new SearchItemResponse(
                SearchType.USER.wire(), row.getId(), row.getNickname(), null,
                List.of(), List.of(),
                new UserBrief(row.getId(), row.getUsername(), row.getNickname(),
                        row.getAvatarUrl(), row.getRole()),
                null, null, null, null, null, row.getBio(), row.getCreatedAt());
    }

    private SearchItemResponse toTagItem(TagSearchRow row, List<String> terms) {
        return new SearchItemResponse(
                SearchType.TAG.wire(), row.getId(), row.getName(), null,
                highlights(row.getName(), terms), List.of(),
                null, null, null, null, null,
                new SearchStats(null, null, null, row.getPostCount(), row.getQuestionCount()),
                null, row.getCreatedAt());
    }

    private UserBrief author(Long id, String username, String nickname, String avatarUrl, String role) {
        if (id == null) {
            return null;
        }
        return new UserBrief(id, username, nickname, avatarUrl, role);
    }

    private SearchBoardBrief board(Long id, String name) {
        if (id == null) {
            return null;
        }
        return new SearchBoardBrief(id, name);
    }

    private List<SearchHighlight> highlights(String text, List<String> terms) {
        return toHighlights(SearchSnippet.highlightRanges(text, terms));
    }

    private List<SearchHighlight> toHighlights(List<SearchSnippet.Range> ranges) {
        if (ranges == null || ranges.isEmpty()) {
            return List.of();
        }
        List<SearchHighlight> result = new ArrayList<>(ranges.size());
        for (SearchSnippet.Range range : ranges) {
            result.add(new SearchHighlight(range.start(), range.end()));
        }
        return List.copyOf(result);
    }

    private int safeInt(Integer value) {
        return value == null ? 0 : value;
    }

    private record TypeQuery(boolean fulltext, int total) {
    }
}
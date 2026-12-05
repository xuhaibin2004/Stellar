package com.stellarloft.content.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.SearchBoardBrief;
import com.stellarloft.content.vo.SearchFilterEcho;
import com.stellarloft.content.vo.SearchGroupResponse;
import com.stellarloft.content.vo.SearchHighlight;
import com.stellarloft.content.vo.SearchItemResponse;
import com.stellarloft.content.vo.SearchOverviewResponse;
import com.stellarloft.content.vo.SearchPageResponse;
import com.stellarloft.content.vo.SearchStats;
import com.stellarloft.content.vo.SearchSuggestionResponse;
import com.stellarloft.content.vo.SearchTagBrief;
import com.stellarloft.content.map.SearchMapper;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.support.AnswerSearchRow;
import com.stellarloft.content.support.PostSearchRow;
import com.stellarloft.content.support.QuestionSearchRow;
import com.stellarloft.content.support.SearchFilter;
import com.stellarloft.content.support.SearchTagRow;
import com.stellarloft.content.support.TagRow;
import com.stellarloft.content.support.TitleSuggestRow;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.SearchService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.domain.service.SearchQueryNormalizer;
import com.stellarloft.content.domain.service.SearchSnippet;
import com.stellarloft.content.domain.service.SearchSort;
import com.stellarloft.content.domain.service.SearchType;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.api.UserSearchItem;
import com.stellarloft.identity.api.UserSearchPage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 搜索服务实现：统一清洗 → 过滤解析（存在性 / 区间 / 适用矩阵）→ 逐类型计数 → 取列表 → 生成摘要与高亮。
 *
 * <p>严格与宽松的分界：分类型接口拒绝不适用的过滤与排序（400/10001）；概览接口宽松，
 * 过滤条件只作用于适用的内容类型，user / tag 原样返回，前端靠 {@code filters} 回显判断生效条件。
 * 日志只记录类型 / 数量 / 是否全文，禁止打印搜索词、术语、摘要、标题与用户名。
 *
 * <p><b>搜索按标签匹配内容（设计文档 6）</b>：把整个规范化查询词当作候选标签名精确命中启用标签
 * （含别名）后，该标签下的帖子 / 问题一并纳入结果，排序在 {@code relevance} 下优先。
 * 两处必须小心：文本条件与标签 {@code OR} 必须被同一对括号包住（否则 {@code OR} 越过可见性门造成
 * 泄漏），以及「全文为 0 才回退 {@code LIKE}」的判定只能用纯文本计数（否则 {@code C++} 漏结果）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SearchServiceImpl implements SearchService {

    private static final int MAX_LIMIT = 10;
    private static final int SUGGEST_TAGS = 3;
    private static final int SUGGEST_USERS = 3;
    private static final int SUGGEST_TITLES = 2;

    /** 经由别名命中的标签，摘要 / 副标题前缀（设计文档 5.7） */
    private static final String ALIAS_SNIPPET_PREFIX = "别名：";

    /** 内容类型被作者互黑短路时的计数占位：0 且无全文标志，不再触达内容查询 */
    private static final TypeQuery EMPTY_QUERY = new TypeQuery(false, 0);

    private final SearchMapper searchMapper;
    private final UserFacade userFacade;
    private final BoardService boardService;
    private final TagService tagService;

    /**
     * 搜索概览。
     *
     * <p><b>刻意不加 {@code @Transactional}</b>：用户搜索已迁至 identity（跨服务 Feign），
     * 在事务内发 RPC 会让数据库连接在整个远程往返期间持锁，identity 抖动时直接占满连接池。
     * 搜索是纯读路径，逐条自动提交的读一致性足够；代价是 counts 与列表可能来自不同时刻，
     * 这在搜索场景可接受（架构红线 #3：无长事务持锁 RPC）。
     */
    @Override
    public SearchOverviewResponse overview(String query, int limit, Long viewerId, SearchFilter rawFilter) {
        String normalized = requireQuery(query);
        List<String> terms = SearchQueryNormalizer.terms(normalized);
        String booleanQuery = SearchQueryNormalizer.booleanQuery(terms);
        List<String> patterns = SearchQueryNormalizer.containsPatterns(terms);
        int effectiveLimit = clampLimit(limit);
        List<Long> blockedIds = blockedIds(viewerId);
        // 宽松口径：过滤只作用于适用的内容类型（solved 对 post、全部条件对 user / tag 自然无效）
        SearchFilter filter = resolveFilter(rawFilter);
        boolean authorBlocked = isAuthorBlocked(filter, blockedIds);
        // 标签命中只解析一次，post / question 两个分组共用（同一查询词最多命中 1 个标签）
        Long matchedTagId = matchedTagId(terms);

        // USER 的计数与列表共用同一次 RPC：用户数据在 identity 侧，
        // 分两次调用会让一次 overview 打两个 searchUsers（P1-1）。
        String joined = SearchQueryNormalizer.joined(terms);
        UserSearchPage userPage = userFacade.searchUsers(patterns, joined,
                SearchQueryNormalizer.prefixPattern(joined), SearchSort.RELEVANCE.wire(),
                0, effectiveLimit, blockedIds);

        Map<SearchType, TypeQuery> plan = new EnumMap<>(SearchType.class);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (SearchType type : SearchType.values()) {
            TypeQuery typeQuery;
            if (type == SearchType.USER) {
                typeQuery = new TypeQuery(false, (int) Math.min(userPage.total(), Integer.MAX_VALUE));
            } else {
                typeQuery = authorBlocked && type.isContent()
                        ? EMPTY_QUERY
                        : countType(type, terms, booleanQuery, patterns, blockedIds, filter, matchedTagId);
            }
            plan.put(type, typeQuery);
            counts.put(type.wire(), typeQuery.total());
        }

        List<SearchGroupResponse> groups = new ArrayList<>(SearchType.values().length);
        for (SearchType type : SearchType.values()) {
            TypeQuery typeQuery = plan.get(type);
            List<SearchItemResponse> items;
            if (typeQuery.total() == 0) {
                items = List.of();
            } else if (type == SearchType.USER) {
                items = userPage.items().stream().map(this::toUserItem).toList();
            } else {
                items = items(type, terms, booleanQuery, patterns, typeQuery.fulltext(),
                        SearchSort.RELEVANCE.wire(), 0, effectiveLimit, blockedIds, filter, matchedTagId);
            }
            groups.add(new SearchGroupResponse(type.wire(), typeQuery.total(), items));
        }
        log.debug("搜索完成: mode=overview, types={}, limit={}", groups.size(), effectiveLimit);
        return new SearchOverviewResponse(normalized, counts, groups, echoOf(filter));
    }

    /** 分类型搜索。事务口径同 {@link #overview}：纯读 + 跨服务 RPC，不进事务。 */
    @Override
    public SearchPageResponse search(String query, String type, int page, int pageSize, String sort,
                                     Long viewerId, SearchFilter rawFilter) {
        String normalized = requireQuery(query);
        SearchType searchType = SearchType.fromWire(type);
        SearchSort searchSort = assertSortApplicable(searchType, SearchSort.fromWire(sort));
        SearchFilter filter = resolveFilterForType(searchType, rawFilter);
        List<String> terms = SearchQueryNormalizer.terms(normalized);
        String booleanQuery = SearchQueryNormalizer.booleanQuery(terms);
        List<String> patterns = SearchQueryNormalizer.containsPatterns(terms);
        List<Long> blockedIds = blockedIds(viewerId);
        boolean authorBlocked = isAuthorBlocked(filter, blockedIds);
        // 即使请求的是 user / tag 页签也照常解析：counts 里 post / question 的角标必须与切页签后一致
        Long matchedTagId = matchedTagId(terms);
        String joined = SearchQueryNormalizer.joined(terms);
        long offsetLong = (long) (page - 1) * pageSize;

        // 请求的页签就是 USER 时，当前页 RPC 已经带回 total，不必再为角标单独打一次（P1-1）
        UserSearchPage userPage = searchType == SearchType.USER
                ? userFacade.searchUsers(patterns, joined, SearchQueryNormalizer.prefixPattern(joined),
                searchSort.wire(), offsetLong > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) offsetLong,
                pageSize, blockedIds)
                : null;

        Map<SearchType, TypeQuery> plan = new EnumMap<>(SearchType.class);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (SearchType each : SearchType.values()) {
            TypeQuery typeQuery;
            if (each == SearchType.USER && userPage != null) {
                typeQuery = new TypeQuery(false, (int) Math.min(userPage.total(), Integer.MAX_VALUE));
            } else {
                // 指定作者与查看者互黑：内容类型计数直接 0 不查库，防止通过搜索探测对方作品（与列表口径一致）
                typeQuery = authorBlocked && each.isContent()
                        ? EMPTY_QUERY
                        : countType(each, terms, booleanQuery, patterns, blockedIds, filter, matchedTagId);
            }
            plan.put(each, typeQuery);
            counts.put(each.wire(), typeQuery.total());
        }

        TypeQuery current = plan.get(searchType);
        List<SearchItemResponse> list;
        if (current.total() == 0 || offsetLong >= current.total() || offsetLong > Integer.MAX_VALUE) {
            list = List.of();
        } else if (userPage != null) {
            list = userPage.items().stream().map(this::toUserItem).toList();
        } else {
            list = items(searchType, terms, booleanQuery, patterns, current.fulltext(), searchSort.wire(),
                    (int) offsetLong, pageSize, blockedIds, filter, matchedTagId);
        }
        log.debug("搜索完成: type={}, total={}, fulltext={}", searchType.wire(), current.total(), current.fulltext());
        return new SearchPageResponse(normalized, searchType.wire(), counts,
                new PageResult<>(list, current.total(), page, pageSize), echoOf(filter), searchSort.wire());
    }

    /** 搜索联想。事务口径同 {@link #overview}：纯读 + 跨服务 RPC，不进事务。 */
    @Override
    public List<SearchSuggestionResponse> suggest(String query, int limit, Long viewerId) {
        String normalized = requireQuery(query);
        List<String> terms = SearchQueryNormalizer.terms(normalized);
        String q = SearchQueryNormalizer.joined(terms);
        String prefix = SearchQueryNormalizer.prefixPattern(q);
        String pattern = SearchQueryNormalizer.containsPattern(q);
        int effectiveLimit = clampLimit(limit);
        List<Long> blockedIds = blockedIds(viewerId);

        List<SearchSuggestionResponse> all = new ArrayList<>();
        for (TagRow row : searchMapper.suggestTags(q, prefix, pattern,
                Math.min(SUGGEST_TAGS, effectiveLimit))) {
            all.add(new SearchSuggestionResponse(SearchType.TAG.wire(), row.getId(), row.getName(),
                    tagSubtitle(row), highlights(row.getName(), terms)));
        }
        for (UserSearchItem row : userFacade.suggestUsers(q, prefix, pattern,
                Math.min(SUGGEST_USERS, effectiveLimit), blockedIds)) {
            String text = row.nickname() == null || row.nickname().isBlank()
                    ? row.username() : row.nickname();
            all.add(new SearchSuggestionResponse(SearchType.USER.wire(), row.id(), text,
                    "@" + row.username(), highlights(text, terms)));
        }
        for (TitleSuggestRow row : searchMapper.suggestPostTitles(q, prefix, pattern,
                Math.min(SUGGEST_TITLES, effectiveLimit), blockedIds)) {
            all.add(new SearchSuggestionResponse(SearchType.POST.wire(), row.getId(), row.getTitle(),
                    "帖子", highlights(row.getTitle(), terms)));
        }
        for (TitleSuggestRow row : searchMapper.suggestQuestionTitles(q, prefix, pattern,
                Math.min(SUGGEST_TITLES, effectiveLimit), blockedIds)) {
            all.add(new SearchSuggestionResponse(SearchType.QUESTION.wire(), row.getId(), row.getTitle(),
                    "问题", highlights(row.getTitle(), terms)));
        }
        List<SearchSuggestionResponse> result = all.size() > effectiveLimit
                ? List.copyOf(all.subList(0, effectiveLimit)) : List.copyOf(all);
        log.debug("搜索完成: mode=suggest, size={}", result.size());
        return result;
    }

    private List<Long> blockedIds(Long viewerId) {
        return viewerId == null ? List.of() : userFacade.listBlockedRelationIds(viewerId);
    }

    private String requireQuery(String raw) {
        String normalized = SearchQueryNormalizer.normalize(raw);
        if (normalized.isEmpty() || SearchQueryNormalizer.terms(normalized).isEmpty()) {
            // 只输入引号 / 空白等清洗后没有术语的查询也要拒绝，否则 <foreach> 会生成空 SQL
            throw new BizException(ErrorCode.VALIDATION_FAILED, "搜索词不能为空");
        }
        return normalized;
    }

    /** 排序值解析 + 类型适用矩阵：likes 仅 post / answer，问题与 user / tag 显式拒绝 */
    private SearchSort assertSortApplicable(SearchType type, SearchSort sort) {
        if (sort == SearchSort.LIKES) {
            if (type == SearchType.QUESTION) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "问题不支持按点赞排序");
            }
            if (type == SearchType.USER || type == SearchType.TAG) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "user / tag 不支持按点赞排序");
            }
        }
        return sort;
    }

    /** 严格口径（分类型接口）：先拒绝不适用的过滤，再走共用存在性与区间校验 */
    private SearchFilter resolveFilterForType(SearchType type, SearchFilter filter) {
        if (!type.isContent()) {
            if (!filter.isEmpty()) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "user / tag 类型不支持内容过滤条件");
            }
            return filter;
        }
        if (type == SearchType.POST && filter.solved() != null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "solved 仅适用于 question / answer");
        }
        return resolveFilter(filter);
    }

    /**
     * 共用校验：板块 / 标签不存在 → 404/20004（复用列表口径；停用板块与标签允许过滤，既有内容仍可访问）；
     * from &gt; to → 400/10001。日期到区间边界的换算在控制器完成，这里只校验换算后的闭开区间非空。
     */
    private SearchFilter resolveFilter(SearchFilter filter) {
        if (filter.isEmpty()) {
            return filter;
        }
        if (filter.boardId() != null) {
            boardService.requireById(filter.boardId());
        }
        if (filter.tagId() != null) {
            tagService.requireById(filter.tagId());
        }
        if (filter.fromInclusive() != null && filter.toExclusive() != null
                && !filter.fromInclusive().isBefore(filter.toExclusive())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "from 不能晚于 to");
        }
        return filter;
    }

    /** 指定作者与查看者互黑：公开口径直接空页 / 空分组（counts 中内容类型为 0），不发出任何内容查询 */
    private static boolean isAuthorBlocked(SearchFilter filter, List<Long> blockedIds) {
        return filter.authorId() != null && blockedIds.contains(filter.authorId());
    }

    /** 由换算后的闭开区间还原请求原值（toExclusive −1 天即请求的截止日） */
    private static SearchFilterEcho echoOf(SearchFilter filter) {
        return SearchFilterEcho.of(filter.boardId(), filter.tagId(), filter.authorId(),
                filter.fromInclusive(), filter.toExclusive(), filter.solved());
    }

    private int clampLimit(int limit) {
        return Math.max(1, Math.min(limit, MAX_LIMIT));
    }

    /**
     * 整词精确命中启用标签（名称或任一别名，大小写不敏感）→ 规范标签 ID；没有命中返回 null。
     *
     * <p>刻意保守（设计文档 6.1）：{@code Java 并发} 不会因为存在标签「Java」就把所有 Java 帖子拉进来，
     * 这类需求用 {@code tagId} 过滤满足。停用标签不参与匹配。
     */
    private Long matchedTagId(List<String> terms) {
        List<Long> ids = searchMapper.selectActiveTagIdsByExactMatch(SearchQueryNormalizer.joined(terms));
        return ids == null || ids.isEmpty() ? null : ids.get(0);
    }

    private TypeQuery countType(SearchType type, List<String> terms, String booleanQuery,
                                List<String> patterns, List<Long> blockedIds, SearchFilter filter,
                                Long matchedTagId) {
        if (type == SearchType.USER) {
            // user / tag 不受内容过滤影响（resolver 不把 f 传给这两类查询）
            // 用户数据归 identity：计数与列表都走内部接口，content 库不再有 t_user。
            // q / prefix 必须与列表查询一致，否则 identity 侧排序口径与角标会分叉。
            String joined = SearchQueryNormalizer.joined(terms);
            long total = userFacade.searchUsers(patterns, joined,
                    SearchQueryNormalizer.prefixPattern(joined), SearchSort.RELEVANCE.wire(),
                    0, 1, blockedIds).total();
            return new TypeQuery(false, (int) Math.min(total, Integer.MAX_VALUE));
        }
        if (type == SearchType.TAG) {
            return new TypeQuery(false, searchMapper.countTags(patterns));
        }
        // 回答没有自己的标签，不参与标签命中（6.1）
        Long tagId = type.supportsTagMatch() ? matchedTagId : null;
        boolean fulltext = SearchQueryNormalizer.fullTextEligible(terms);
        // 第一步：纯文本计数。回退判定只看它（6.3）——否则 C++ 被标签命中后不再回退 LIKE，
        // 正文里写了 C++ 却没打标签的帖子会被漏掉。
        int total = countContent(type, booleanQuery, patterns, fulltext, blockedIds, filter, null);
        if (fulltext && total == 0) {
            // C++ / C# / 纯符号 / 停用词等：全文 0 结果时用 LIKE 再确认一次（两次计数都带过滤条件）
            fulltext = false;
            total = countContent(type, booleanQuery, patterns, false, blockedIds, filter, null);
        }
        if (tagId != null) {
            // 第二步：文本 OR 标签。即使纯文本已 > 0 也必须重算，否则 counts 与列表口径不一致
            total = countContent(type, booleanQuery, patterns, fulltext, blockedIds, filter, tagId);
        }
        return new TypeQuery(fulltext, total);
    }

    private int countContent(SearchType type, String booleanQuery, List<String> patterns,
                             boolean fulltext, List<Long> blockedIds, SearchFilter filter,
                             Long matchedTagId) {
        return switch (type) {
            case POST -> searchMapper.countPosts(booleanQuery, patterns, fulltext, blockedIds, filter,
                    matchedTagId);
            case QUESTION -> searchMapper.countQuestions(booleanQuery, patterns, fulltext, blockedIds, filter,
                    matchedTagId);
            case ANSWER -> searchMapper.countAnswers(booleanQuery, patterns, fulltext, blockedIds, filter);
            default -> throw new IllegalStateException("非内容类型: " + type);
        };
    }

    private List<SearchItemResponse> items(SearchType type, List<String> terms, String booleanQuery,
                                           List<String> patterns, boolean fulltext, String sort,
                                           int offset, int limit, List<Long> blockedIds, SearchFilter filter,
                                           Long matchedTagId) {
        return switch (type) {
            case POST -> {
                List<PostSearchRow> rows = searchMapper.searchPosts(booleanQuery, patterns, fulltext, sort,
                        offset, limit, blockedIds, filter, matchedTagId);
                Map<Long, List<SearchTagBrief>> tags = postTags(rows);
                yield rows.stream().map(row -> toPostItem(row, terms,
                        tagsOf(tags, row.getId()), matchedTagId)).toList();
            }
            case QUESTION -> {
                List<QuestionSearchRow> rows = searchMapper.searchQuestions(booleanQuery, patterns, fulltext,
                        sort, offset, limit, blockedIds, filter, matchedTagId);
                Map<Long, List<SearchTagBrief>> tags = questionTags(rows);
                yield rows.stream().map(row -> toQuestionItem(row, terms,
                        tagsOf(tags, row.getId()), matchedTagId)).toList();
            }
            case ANSWER -> searchMapper.searchAnswers(booleanQuery, patterns, fulltext, sort, offset, limit,
                            blockedIds, filter)
                    .stream().map(row -> toAnswerItem(row, terms)).toList();
            case USER -> userFacade.searchUsers(patterns,
                            SearchQueryNormalizer.joined(terms),
                            SearchQueryNormalizer.prefixPattern(SearchQueryNormalizer.joined(terms)),
                            sort, offset, limit, blockedIds)
                    .items().stream().map(this::toUserItem).toList();
            case TAG -> searchMapper.searchTags(SearchQueryNormalizer.joined(terms),
                            SearchQueryNormalizer.prefixPattern(SearchQueryNormalizer.joined(terms)),
                            patterns, sort, offset, limit)
                    .stream().map(row -> toTagItem(row, terms)).toList();
        };
    }

    /** 一页帖子的标签：每页只查一次（6.4），空页不发查询避免 {@code IN ()} */
    private Map<Long, List<SearchTagBrief>> postTags(List<PostSearchRow> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        return groupTags(searchMapper.selectTagsByPostIds(rows.stream().map(PostSearchRow::getId).toList()));
    }

    /** 一页问题的标签：同 {@link #postTags} */
    private Map<Long, List<SearchTagBrief>> questionTags(List<QuestionSearchRow> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        return groupTags(searchMapper.selectTagsByQuestionIds(
                rows.stream().map(QuestionSearchRow::getId).toList()));
    }

    /**
     * 取某条内容的标签。{@code Map.of()} 不接受 {@code null} 键，而投影行理论上可能没有 ID
     * （例如测试里只构造了空行），所以这里显式挡一层，避免为一条无 ID 的行抛 NPE 打断整页。
     */
    private static List<SearchTagBrief> tagsOf(Map<Long, List<SearchTagBrief>> tags, Long contentId) {
        if (contentId == null) {
            return List.of();
        }
        return tags.getOrDefault(contentId, List.of());
    }

    private static Map<Long, List<SearchTagBrief>> groupTags(List<SearchTagRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<SearchTagBrief>> grouped = new LinkedHashMap<>();
        for (SearchTagRow row : rows) {
            grouped.computeIfAbsent(row.getContentId(), key -> new ArrayList<>())
                    .add(new SearchTagBrief(row.getTagId(), row.getTagName()));
        }
        return grouped;
    }

    /**
     * 条目是否因标签精确命中而出现：按条目<b>真实关联</b>判定，而不是「整页都算命中」——
     * 同一页里可能既有文本命中也有标签命中，前端只对后者显示徽标（6.4）。
     */
    private static Boolean matchedByTag(List<SearchTagBrief> tags, Long matchedTagId) {
        if (matchedTagId == null || tags.isEmpty()) {
            return false;
        }
        return tags.stream().anyMatch(tag -> matchedTagId.equals(tag.id()));
    }

    private SearchItemResponse toPostItem(PostSearchRow row, List<String> terms,
                                          List<SearchTagBrief> tags, Long matchedTagId) {
        SearchSnippet.Snippet snippet = SearchSnippet.of(row.getContentExcerpt(), terms);
        return new SearchItemResponse(
                SearchType.POST.wire(), row.getId(), row.getTitle(), snippet.text(),
                highlights(row.getTitle(), terms), toHighlights(snippet.highlights()),
                author(row.getAuthorId(), row.getAuthorUsername(), row.getAuthorNickname(),
                        row.getAuthorAvatarUrl(), row.getAuthorRole()),
                board(row.getBoardId(), row.getBoardName()),
                tags, matchedByTag(tags, matchedTagId),
                null, null, null,
                new SearchStats(row.getViewCount(), row.getLikeCount(), row.getCommentCount(), null, null),
                null, row.getPublishedAt());
    }

    private SearchItemResponse toQuestionItem(QuestionSearchRow row, List<String> terms,
                                              List<SearchTagBrief> tags, Long matchedTagId) {
        SearchSnippet.Snippet snippet = SearchSnippet.of(row.getContentExcerpt(), terms);
        return new SearchItemResponse(
                SearchType.QUESTION.wire(), row.getId(), row.getTitle(), snippet.text(),
                highlights(row.getTitle(), terms), toHighlights(snippet.highlights()),
                author(row.getAuthorId(), row.getAuthorUsername(), row.getAuthorNickname(),
                        row.getAuthorAvatarUrl(), row.getAuthorRole()),
                board(row.getBoardId(), row.getBoardName()),
                tags, matchedByTag(tags, matchedTagId),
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
                null, List.of(), false, row.getQuestionId(), null, null, null, null, row.getCreatedAt());
    }

    private SearchItemResponse toUserItem(UserSearchItem row) {
        return new SearchItemResponse(
                SearchType.USER.wire(), row.id(), row.nickname(), null,
                List.of(), List.of(),
                new UserBrief(row.id(), row.username(), row.nickname(),
                        row.avatarUrl(), row.role()),
                null, List.of(), false, null, null, null, null, row.bio(), row.createdAt());
    }

    private SearchItemResponse toTagItem(TagRow row, List<String> terms) {
        // 经由别名命中时，摘要位置写「别名：xxx」，让用户知道为什么这个标签会出现
        String snippet = StringUtils.hasText(row.getAlias()) ? ALIAS_SNIPPET_PREFIX + row.getAlias() : null;
        return new SearchItemResponse(
                SearchType.TAG.wire(), row.getId(), row.getName(), snippet,
                highlights(row.getName(), terms), List.of(),
                null, null, List.of(), false, null, null, null,
                new SearchStats(null, null, null, row.getPostCount(), row.getQuestionCount()),
                null, row.getCreatedAt());
    }

    /** 标签联想副标题：别名命中时先写「别名：xxx」，再写内容数 */
    private String tagSubtitle(TagRow row) {
        String contents = safeInt(row.getPostCount()) + safeInt(row.getQuestionCount()) + " 内容";
        return StringUtils.hasText(row.getAlias())
                ? ALIAS_SNIPPET_PREFIX + row.getAlias() + " · " + contents
                : "标签 · " + contents;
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

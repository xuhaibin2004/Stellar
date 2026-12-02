package com.stellarloft.content.service;

import com.stellarloft.content.support.SearchFilter;
import com.stellarloft.content.vo.SearchOverviewResponse;
import com.stellarloft.content.vo.SearchPageResponse;
import com.stellarloft.content.vo.SearchSuggestionResponse;

import java.util.List;

/**
 * 全站搜索（只读）：概览 / 分类型分页 / 联想。
 */
public interface SearchService {

    /** 五种类型各返回前 {@code limit} 条与全量总数；不做跨类型混排（游客）。 */
    default SearchOverviewResponse overview(String query, int limit) {
        return overview(query, limit, null);
    }

    /** 五种类型各返回前 {@code limit} 条与全量总数；{@code viewerId} 非空时过滤双向拉黑关系。 */
    default SearchOverviewResponse overview(String query, int limit, Long viewerId) {
        return overview(query, limit, viewerId, SearchFilter.none());
    }

    /**
     * 带内容过滤的概览（宽松口径）：过滤条件只作用于适用的内容类型，user / tag 原样返回；
     * 分类型接口的严格拒绝（400）不适用于概览，前端靠 {@code filters} 回显知道当前生效的条件。
     */
    SearchOverviewResponse overview(String query, int limit, Long viewerId, SearchFilter filter);

    /** 分类型分页；{@code sort} 仅支持 relevance / latest（游客）。 */
    default SearchPageResponse search(String query, String type, int page, int pageSize, String sort) {
        return search(query, type, page, pageSize, sort, null);
    }

    /** 分类型分页；{@code sort} 支持 relevance / latest；{@code viewerId} 非空时过滤双向拉黑关系。 */
    default SearchPageResponse search(String query, String type, int page, int pageSize, String sort,
                                      Long viewerId) {
        return search(query, type, page, pageSize, sort, viewerId, SearchFilter.none());
    }

    /**
     * 带内容过滤的分类型分页（严格口径）：{@code type=user|tag} 传任何内容过滤参数、
     * {@code type=post} 传 {@code solved}、排序超出该类型适用范围，均 400/10001。
     * {@code sort} 仅支持 relevance / latest / hot / likes（likes 仅 post / answer）。
     */
    SearchPageResponse search(String query, String type, int page, int pageSize, String sort,
                              Long viewerId, SearchFilter filter);

    /** 标签 / 用户 / 帖子标题 / 问题标题混合联想（游客）。 */
    default List<SearchSuggestionResponse> suggest(String query, int limit) {
        return suggest(query, limit, null);
    }

    /** 标签 / 用户 / 帖子标题 / 问题标题混合联想；{@code viewerId} 非空时过滤双向拉黑关系。 */
    List<SearchSuggestionResponse> suggest(String query, int limit, Long viewerId);
}

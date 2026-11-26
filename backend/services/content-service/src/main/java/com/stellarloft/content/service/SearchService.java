package com.stellarloft.content.service;

import com.stellarloft.content.vo.SearchOverviewResponse;
import com.stellarloft.content.vo.SearchPageResponse;
import com.stellarloft.content.vo.SearchSuggestionResponse;

import java.util.List;

/**
 * 全站搜索（只读）：概览 / 分类型分页 / 联想。
 */
public interface SearchService {

    /** 五种类型各返回前 {@code limit} 条与全量总数；不做跨类型混排。 */
    SearchOverviewResponse overview(String query, int limit);

    /** 分类型分页；{@code sort} 仅支持 relevance / latest。 */
    SearchPageResponse search(String query, String type, int page, int pageSize, String sort);

    /** 标签 / 用户 / 帖子标题 / 问题标题混合联想。 */
    List<SearchSuggestionResponse> suggest(String query, int limit);
}
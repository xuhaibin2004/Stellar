package com.stellarloft.identity.api;

import java.util.List;

/**
 * 用户搜索联想请求体（content → identity 内部接口）。
 *
 * <p>与 {@link UserSearchQuery} 同源：{@code excludeUserIds} 可能上千个 ID，
 * {@code pattern} 是含逗号的 LIKE 模式，两者都经不起 GET Query 的逗号拆分与 8KB 请求头上限。
 *
 * @param q              合并后的查询词（可空）
 * @param prefix         前缀模式（可空）
 * @param pattern        包含模式（必填，单个模式，绝不被拆分）
 * @param limit          最多返回条数
 * @param excludeUserIds 双向拉黑过滤的用户 ID（可空）
 */
public record UserSuggestQuery(
        String q,
        String prefix,
        String pattern,
        int limit,
        List<Long> excludeUserIds
) {

    public UserSuggestQuery {
        excludeUserIds = excludeUserIds == null ? List.of() : List.copyOf(excludeUserIds);
    }
}

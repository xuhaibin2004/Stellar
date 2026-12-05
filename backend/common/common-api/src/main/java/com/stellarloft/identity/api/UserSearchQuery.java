package com.stellarloft.identity.api;

import java.util.List;

/**
 * 用户搜索请求体（content → identity 内部接口）。
 *
 * <p><b>为什么是 POST + JSON Body 而不是 GET Query</b>：
 * <ul>
 *   <li>{@code excludeUserIds} 最多可带上千个雪花 ID，序列化后约 20–35KB，远超 Tomcat
 *       默认 8KB 请求头限制——长拉黑列表会让搜索直接 400/431；</li>
 *   <li>{@code @RequestParam List<String> patterns} 会被 Spring MVC 按逗号拆分，
 *       单元素模式 {@code "a,b"} 会被静默改写成两个 LIKE 模式 {@code ["%a", "b%"]}。</li>
 * </ul>
 *
 * @param patterns       已归一化的 LIKE 模式（逐词 AND、词内 username/nickname OR）
 * @param q              合并后的查询词（relevance 排序用，可空）
 * @param prefix         前缀模式（suggest 排序用，可空）
 * @param sort           排序：relevance / suggest / newest
 * @param offset         偏移量
 * @param limit          每页条数
 * @param excludeUserIds 双向拉黑过滤的用户 ID（可空）
 */
public record UserSearchQuery(
        List<String> patterns,
        String q,
        String prefix,
        String sort,
        int offset,
        int limit,
        List<Long> excludeUserIds
) {

    public UserSearchQuery {
        patterns = patterns == null ? List.of() : List.copyOf(patterns);
        excludeUserIds = excludeUserIds == null ? List.of() : List.copyOf(excludeUserIds);
        sort = sort == null || sort.isBlank() ? "relevance" : sort;
    }
}

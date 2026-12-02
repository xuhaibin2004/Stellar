package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

/**
 * 「内容 → 标签」批量投影行（帖子与问题共用，{@code content_id} 是帖子或问题 ID）。
 *
 * <p>用于搜索结果每页一次性加载标签摘要，禁止逐条查询造成 N+1。刻意用 Lombok 普通类而不是
 * record：MyBatis 对多字段 record 的构造器自动映射不可靠（与其它 {@code *SearchRow} 一致）。
 */
@Getter
@Setter
public class SearchTagRow {
    private Long contentId;
    private Long tagId;
    private String tagName;
}

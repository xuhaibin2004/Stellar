package com.stellarloft.content.support;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 标签搜索结果 / 联想行（标签治理轮次起合并 {@code TagSearchRow} 与 {@code TagSuggestRow}）。
 *
 * <p>{@code alias} 非空表示该行是「经由别名命中」的规范标签，展示时副标题写「别名：xxx」；
 * 别名与标签名同时命中时优先展示名称命中（{@code alias} 仍可能非空，由调用方按需使用）。
 */
@Getter
@Setter
public class TagRow {
    private Long id;
    private String name;
    private Integer postCount;
    private Integer questionCount;
    private LocalDateTime createdAt;

    /** 命中的别名文本；名称命中且没有别名命中时为 null */
    private String alias;
}

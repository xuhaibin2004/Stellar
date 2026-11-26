package com.stellarloft.content.vo;

/**
 * 标签引用（只读快照）。
 *
 * <p>供同候选但不持有标签实体的模块（qa 建问题/改问题）关联标签使用。
 */
public record TagRef(Long id, String name) {
}
package com.stellarloft.content.vo;

/**
 * 板块引用（只读快照）。
 *
 * <p>供同候选但不持有板块实体的模块（qa 建问题/改问题）判断板块存在性、启停状态与计数口径；
 * 只暴露展示与校验所需的四个字段，不含审计列。
 */
public record BoardRef(Long id, String slug, String name, Integer isActive) {
}
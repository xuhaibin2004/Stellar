package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * 搜索概览：五种类型各返回前 N 条与全量总数，不做跨类型分数混排。
 */
@Schema(description = "搜索概览")
public record SearchOverviewResponse(
        @Schema(description = "归一化后的搜索词") String query,
        @Schema(description = "五种类型的全量命中数；值永远是 JSON 数字") Map<String, Integer> counts,
        @Schema(description = "固定按 post / question / answer / user / tag 顺序返回") List<SearchGroupResponse> groups
) {
}
package com.stellarloft.content.vo;

import com.stellarloft.common.api.PageResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/** 分类型搜索的一页结果（counts 供前端渲染 Tab 角标，counts 与过滤后的结果集同一口径）。 */
@Schema(description = "分类型搜索结果")
public record SearchPageResponse(
        @Schema(description = "归一化后的搜索词") String query,
        @Schema(description = "当前类型") String type,
        @Schema(description = "五种类型的全量命中数（内容类型按过滤条件统计；user / tag 不受内容过滤影响）")
        Map<String, Integer> counts,
        @Schema(description = "分页结果") PageResult<SearchItemResponse> page,
        @Schema(description = "过滤条件回显") SearchFilterEcho filters,
        @Schema(description = "生效的排序：relevance / latest / hot / likes") String sort
) {
}

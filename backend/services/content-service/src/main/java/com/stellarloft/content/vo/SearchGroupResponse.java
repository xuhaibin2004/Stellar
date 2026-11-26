package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 概览里的一个类型分组。 */
@Schema(description = "搜索概览分组")
public record SearchGroupResponse(
        @Schema(description = "类型：post / question / answer / user / tag") String type,
        @Schema(description = "该类型全量命中数") int total,
        @Schema(description = "前 N 条结果") List<SearchItemResponse> items
) {
}
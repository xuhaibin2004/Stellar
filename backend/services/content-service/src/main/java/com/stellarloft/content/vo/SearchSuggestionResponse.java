package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 搜索联想项：subtitle 由服务端拼好，前端直接显示。 */
@Schema(description = "搜索联想项")
public record SearchSuggestionResponse(
        @Schema(description = "类型：post / question / user / tag") String type,
        @Schema(description = "目标 ID（字符串形式）") Long id,
        @Schema(description = "展示文本") String text,
        @Schema(description = "副标题（标签带内容数、用户带 @username）") String subtitle,
        @Schema(description = "文本高亮区间，永远返回数组") List<SearchHighlight> highlights
) {
}

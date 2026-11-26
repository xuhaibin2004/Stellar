package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 搜索结果里的板块摘要。 */
@Schema(description = "板块摘要")
public record SearchBoardBrief(
        @Schema(description = "板块 ID（字符串形式）") Long id,
        @Schema(description = "板块名") String name
) {
}

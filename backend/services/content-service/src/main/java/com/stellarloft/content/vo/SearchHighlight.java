package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 高亮区间：{@code start} / {@code end} 是文本的 UTF-16 偏移，{@code end} 为开区间。
 */
@Schema(description = "高亮区间（UTF-16 偏移，end 开区间）")
public record SearchHighlight(
        @Schema(description = "起始偏移（含）") int start,
        @Schema(description = "结束偏移（不含）") int end
) {
}

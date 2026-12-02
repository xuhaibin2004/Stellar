package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 搜索结果里的标签摘要（设计文档 6.4）。
 *
 * <p>与 {@link SearchBoardBrief} 同风格：只带展示需要的 ID 与名称，不含计数与启停状态
 * （点进标签详情再取）。停用标签照常展示——内容是真实关联了它，按 5.7 口径前端可自行置灰。
 */
@Schema(description = "标签摘要")
public record SearchTagBrief(
        @Schema(description = "标签 ID（字符串形式）") Long id,
        @Schema(description = "标签名") String name
) {
}

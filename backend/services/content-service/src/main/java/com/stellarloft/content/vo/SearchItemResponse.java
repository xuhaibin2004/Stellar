package com.stellarloft.content.vo;

import com.stellarloft.identity.api.UserBrief;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 搜索结果条目：五种类型共用一个结构，未使用的字段为 {@code null}（列表字段为空数组）。
 */
@Schema(description = "搜索结果条目")
public record SearchItemResponse(
        @Schema(description = "类型：post / question / answer / user / tag") String type,
        @Schema(description = "帖子 / 问题 / 回答 / 用户 / 标签 ID（字符串形式）") Long id,
        @Schema(description = "标题（回答类型为所属问题标题，用户为昵称，标签为标签名）") String title,
        @Schema(description = "纯文本摘要（用户 / 标签为 null）", nullable = true) String snippet,
        @Schema(description = "标题高亮区间，永远返回数组") List<SearchHighlight> titleHighlights,
        @Schema(description = "摘要高亮区间，永远返回数组") List<SearchHighlight> snippetHighlights,
        @Schema(description = "作者（已注销时为 null）", nullable = true) UserBrief author,
        @Schema(description = "板块（用户 / 标签 / 回答为 null）", nullable = true) SearchBoardBrief board,
        @Schema(description = "所属问题 ID（仅回答类型）", nullable = true) Long questionId,
        @Schema(description = "回答数（仅问题类型）", nullable = true) Integer answerCount,
        @Schema(description = "是否已解决（仅问题类型）", nullable = true) Boolean solved,
        @Schema(description = "计数摘要", nullable = true) SearchStats stats,
        @Schema(description = "个人简介（仅用户类型）", nullable = true) String bio,
        @Schema(description = "时间（帖子为发布时间，其余为创建时间）") LocalDateTime createdAt
) {
}

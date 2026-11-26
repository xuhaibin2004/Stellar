package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 搜索结果里的计数摘要：按类型只填相关字段，其余为 {@code null}。
 */
@Schema(description = "结果计数（按类型只填相关字段）")
public record SearchStats(
        @Schema(description = "浏览数（帖子 / 问题）", nullable = true) Integer viewCount,
        @Schema(description = "点赞数（帖子）", nullable = true) Integer likeCount,
        @Schema(description = "评论数（帖子）", nullable = true) Integer commentCount,
        @Schema(description = "帖子数（标签）", nullable = true) Integer postCount,
        @Schema(description = "问题数（标签）", nullable = true) Integer questionCount
) {
}

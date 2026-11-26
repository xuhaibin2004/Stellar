package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 帖子列表项（不含正文 contentMarkdown，避免大字段进列表）。
 */
@Schema(description = "帖子列表项")
public record PostListItemResponse(

        @Schema(description = "帖子 ID（字符串形式）")
        Long id,

        @Schema(description = "标题")
        String title,

        @Schema(description = "摘要（服务端生成，≤180 字符）")
        String summary,

        @Schema(description = "状态：公开列表恒为 PUBLISHED；/api/posts/mine 可能为 DRAFT")
        String status,

        @Schema(description = "所属板块摘要")
        BoardBrief board,

        @Schema(description = "标签摘要")
        List<TagBrief> tags,

        @Schema(description = "作者摘要")
        PostAuthorResponse author,

        @Schema(description = "浏览数")
        Integer viewCount,

        @Schema(description = "点赞数")
        Integer likeCount,

        @Schema(description = "评论数（含回复）")
        Integer commentCount,

        @Schema(description = "收藏数")
        Integer favoriteCount,

        @Schema(description = "是否置顶（治理域轮次起真实生效，列表排序首位）")
        Boolean isPinned,

        @Schema(description = "是否加精（治理域轮次起真实生效）")
        Boolean isFeatured,

        @Schema(description = "发布时间（草稿为 null）", nullable = true)
        LocalDateTime publishedAt,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "是否锁定（锁定后禁止新评论；治理域轮次新增）")
        Boolean isLocked
) {

    /** 列表项内的板块摘要 */
    @Schema(description = "板块摘要")
    public record BoardBrief(

            @Schema(description = "板块 ID（字符串形式）")
            Long id,

            @Schema(description = "URL 标识")
            String slug,

            @Schema(description = "展示名")
            String name
    ) {
    }

    /** 列表项内的标签摘要 */
    @Schema(description = "标签摘要")
    public record TagBrief(

            @Schema(description = "标签 ID（字符串形式）")
            Long id,

            @Schema(description = "标签名")
            String name
    ) {
    }
}
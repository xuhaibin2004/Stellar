package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 帖子详情 = 列表项全部字段 + contentMarkdown + updatedAt + lastEditedAt。
 */
@Schema(description = "帖子详情")
public record PostDetailResponse(

        @Schema(description = "帖子 ID（字符串形式）")
        Long id,

        @Schema(description = "标题")
        String title,

        @Schema(description = "摘要")
        String summary,

        @Schema(description = "状态：PUBLISHED / DRAFT / PENDING(待审核，仅作者可见) / REJECTED(未通过，仅作者可见)；HIDDEN 对所有人 404，只在后台出现")
        String status,

        @Schema(description = "所属板块摘要")
        PostListItemResponse.BoardBrief board,

        @Schema(description = "标签摘要")
        List<PostListItemResponse.TagBrief> tags,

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

        @Schema(description = "是否置顶（治理域轮次起真实生效）")
        Boolean isPinned,

        @Schema(description = "是否加精（治理域轮次起真实生效）")
        Boolean isFeatured,

        @Schema(description = "发布时间（草稿为 null）", nullable = true)
        LocalDateTime publishedAt,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "Markdown 原文")
        String contentMarkdown,

        @Schema(description = "更新时间")
        LocalDateTime updatedAt,

        @Schema(description = "最后编辑时间（发布后编辑才有值）", nullable = true)
        LocalDateTime lastEditedAt,

        @Schema(description = "是否锁定（锁定后禁止新评论；治理域轮次新增）")
        Boolean isLocked,

        @Schema(description = "审核未通过原因（仅 REJECTED 有值，作者可见；审核运营轮次新增）", nullable = true)
        String reviewNote
) {
}
package com.stellarloft.content.vo;

import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.vo.PostListItemResponse;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Tag;

/**
 * 问题列表项（不含正文 contentMarkdown，避免大字段进列表）。
 *
 * <p>板块 / 标签 / 作者摘要直接复用内容域的既有结构（{@code qa → content} 方向允许），
 * 前端因此可以复用帖子的 Board / Tag / Author 类型，JSON 形状与帖子列表保持一致。
 */
@Schema(description = "问题列表项")
public record QuestionListItemResponse(

        @Schema(description = "问题 ID（字符串形式）")
        Long id,

        @Schema(description = "标题")
        String title,

        @Schema(description = "摘要（服务端生成，≤180 字符）")
        String summary,

        @Schema(description = "所属板块摘要")
        PostListItemResponse.BoardBrief board,

        @Schema(description = "标签摘要")
        List<PostListItemResponse.TagBrief> tags,

        @Schema(description = "提问者摘要")
        PostAuthorResponse author,

        @Schema(description = "回答数（可见回答：PUBLISHED 且未删除）")
        Integer answerCount,

        @Schema(description = "浏览数（按日去重）")
        Integer viewCount,

        @Schema(description = "是否已解决（存在采纳回答）")
        Boolean isSolved,

        @Schema(description = "采纳的回答 ID；未解决为 null", nullable = true)
        Long acceptedAnswerId,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "是否置顶（治理域轮次新增，列表排序首位）")
        Boolean isPinned,

        @Schema(description = "是否加精（治理域轮次新增）")
        Boolean isFeatured,

        @Schema(description = "是否锁定（锁定后禁止新回答；治理域轮次新增）")
        Boolean isLocked,

        @Schema(description = "状态：公开列表恒为 PUBLISHED；后台列表可能为 HIDDEN（治理域轮次新增）")
        String status
) {
}

package com.stellarloft.content.vo;

import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.vo.PostListItemResponse;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 问题详情 = 列表字段 + Markdown 正文 + 更新时间 / 最后编辑时间。
 */
@Schema(description = "问题详情")
public record QuestionDetailResponse(

        @Schema(description = "问题 ID（字符串形式）")
        Long id,

        @Schema(description = "标题")
        String title,

        @Schema(description = "摘要（服务端生成）")
        String summary,

        @Schema(description = "所属板块摘要")
        PostListItemResponse.BoardBrief board,

        @Schema(description = "标签摘要")
        List<PostListItemResponse.TagBrief> tags,

        @Schema(description = "提问者摘要")
        PostAuthorResponse author,

        @Schema(description = "回答数")
        Integer answerCount,

        @Schema(description = "评论数（含回复，第二十一轮新增）")
        int commentCount,

        @Schema(description = "浏览数")
        Integer viewCount,

        @Schema(description = "是否已解决")
        Boolean isSolved,

        @Schema(description = "采纳的回答 ID", nullable = true)
        Long acceptedAnswerId,

        @Schema(description = "Markdown 正文")
        String contentMarkdown,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "更新时间")
        LocalDateTime updatedAt,

        @Schema(description = "最后编辑时间；从未编辑为 null", nullable = true)
        LocalDateTime lastEditedAt,

        @Schema(description = "是否置顶（治理域轮次新增）")
        Boolean isPinned,

        @Schema(description = "是否加精（治理域轮次新增）")
        Boolean isFeatured,

        @Schema(description = "是否锁定（锁定后禁止新回答；治理域轮次新增）")
        Boolean isLocked,

        @Schema(description = "状态：PUBLISHED / PENDING(待审核，仅提问者可见) / REJECTED(未通过，仅提问者可见)；HIDDEN 对所有人 404（审核运营轮次新增）")
        String status,

        @Schema(description = "审核未通过原因（仅 REJECTED 有值，提问者可见；审核运营轮次新增）", nullable = true)
        String reviewNote
) {

    /**
     * 19 参兼容构造：第二十一轮前的调用方（含既有测试）没有 commentCount。
     * 兼容构造的 commentCount 恒为 0；新增字段不改变既有 JSON 字段名。
     */
    public QuestionDetailResponse(Long id, String title, String summary, PostListItemResponse.BoardBrief board,
                                  List<PostListItemResponse.TagBrief> tags, PostAuthorResponse author,
                                  Integer answerCount, Integer viewCount, Boolean isSolved,
                                  Long acceptedAnswerId, String contentMarkdown, LocalDateTime createdAt,
                                  LocalDateTime updatedAt, LocalDateTime lastEditedAt, Boolean isPinned,
                                  Boolean isFeatured, Boolean isLocked, String status, String reviewNote) {
        this(id, title, summary, board, tags, author, answerCount, 0, viewCount, isSolved, acceptedAnswerId,
                contentMarkdown, createdAt, updatedAt, lastEditedAt, isPinned, isFeatured, isLocked, status,
                reviewNote);
    }
}
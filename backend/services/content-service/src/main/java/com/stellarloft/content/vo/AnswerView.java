package com.stellarloft.content.vo;

import com.stellarloft.content.vo.PostAuthorResponse;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 回答视图：作者摘要复用内容域的既有结构（不含敏感字段）。
 */
@Schema(description = "回答")
public record AnswerView(

        @Schema(description = "回答 ID（字符串形式）")
        Long id,

        @Schema(description = "所属问题 ID")
        Long questionId,

        @Schema(description = "Markdown 正文")
        String contentMarkdown,

        @Schema(description = "回答者摘要")
        PostAuthorResponse author,

        @Schema(description = "是否被采纳")
        Boolean isAccepted,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "更新时间")
        LocalDateTime updatedAt,

        @Schema(description = "最后编辑时间；从未编辑为 null", nullable = true)
        LocalDateTime lastEditedAt,

        @Schema(description = "状态：PUBLISHED / PENDING(待审核) / REJECTED(未通过)；"
                + "公开列表恒为 PUBLISHED，查看者本人的待审/未通过回答才会出现其他值（审核运营轮次新增）")
        String status,

        @Schema(description = "审核未通过原因（仅 REJECTED 有值，回答者可见）", nullable = true)
        String reviewNote,

        @Schema(description = "赞同数（第十七轮新增）")
        int upvoteCount,

        @Schema(description = "反对数（第十七轮新增）")
        int downvoteCount,

        @Schema(description = "得分 = 赞同 − 反对（视图计算，不落库）")
        int score,

        @Schema(description = "当前查看者的投票：UP / DOWN / NONE（游客恒 NONE）")
        String myVote,

        @Schema(description = "评论数（含回复，第十八轮新增）")
        int commentCount
) {

    /** 14 参兼容构造器（第十六 / 十七轮调用方零改动）：评论数缺省 0 */
    public AnswerView(Long id, Long questionId, String contentMarkdown, PostAuthorResponse author,
                      Boolean isAccepted, LocalDateTime createdAt, LocalDateTime updatedAt,
                      LocalDateTime lastEditedAt, String status, String reviewNote,
                      int upvoteCount, int downvoteCount, int score, String myVote) {
        this(id, questionId, contentMarkdown, author, isAccepted, createdAt, updatedAt, lastEditedAt,
                status, reviewNote, upvoteCount, downvoteCount, score, myVote, 0);
    }

    /** 10 参兼容构造器（第十七轮前调用方零改动）：投票字段缺省 0 / NONE，评论数 0 */
    public AnswerView(Long id, Long questionId, String contentMarkdown, PostAuthorResponse author,
                      Boolean isAccepted, LocalDateTime createdAt, LocalDateTime updatedAt,
                      LocalDateTime lastEditedAt, String status, String reviewNote) {
        this(id, questionId, contentMarkdown, author, isAccepted, createdAt, updatedAt, lastEditedAt,
                status, reviewNote, 0, 0, 0, "NONE", 0);
    }
}
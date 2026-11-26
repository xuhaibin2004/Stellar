package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 通知项。actor 为 null 表示系统通知（本轮无入口，仅保留类型）。
 */
@Schema(description = "通知")
public record NotificationResponse(

        @Schema(description = "通知 ID（字符串形式）")
        Long id,

        @Schema(description = "类型：COMMENT_POST / REPLY_COMMENT / LIKE_POST / FAVORITE_POST / "
                + "ANSWER_QUESTION / ACCEPT_ANSWER / FOLLOW_USER / VOTE_ANSWER / ANSWER_COMMENT / "
                + "REPLY_ANSWER_COMMENT / COMMENT_QUESTION / REPLY_QUESTION_COMMENT / REPORT_RESULT / "
                + "CONTENT_MODERATED / ACCOUNT_PUNISHED / "
                + "CONTENT_REVIEWED / BADGE_EARNED / MENTION / DIGEST / SYSTEM")
        String type,

        @Schema(description = "文案快照")
        String content,

        @Schema(description = "触发者；系统通知 / 摘要通知为 null", nullable = true)
        Actor actor,

        @Schema(description = "跳转帖子 ID", nullable = true)
        Long postId,

        @Schema(description = "定位评论 ID（评论/回复通知）", nullable = true)
        Long commentId,

        @Schema(description = "跳转问题 ID（问答通知）", nullable = true)
        Long questionId,

        @Schema(description = "定位回答 ID（回答/采纳通知）", nullable = true)
        Long answerId,

        @Schema(description = "定位回答评论 ID（回答评论 / 回复通知）", nullable = true)
        Long answerCommentId,

        @Schema(description = "定位问题评论 ID（问题评论 / 回复通知）", nullable = true)
        Long questionCommentId,

        @Schema(description = "摘要通知关联的摘要 ID；仅 DIGEST 非空", nullable = true)
        Long digestId,

        @Schema(description = "是否已读（DIGEST 创建即已读）")
        Boolean isRead,

        @Schema(description = "创建时间")
        LocalDateTime createdAt
) {

    /** 触发者摘要：只需要展示用的最小字段 */
    @Schema(description = "触发者摘要")
    public record Actor(

            @Schema(description = "用户 ID（字符串形式）")
            Long id,

            @Schema(description = "昵称")
            String nickname,

            @Schema(description = "头像地址", nullable = true)
            String avatarUrl
    ) {
    }
}
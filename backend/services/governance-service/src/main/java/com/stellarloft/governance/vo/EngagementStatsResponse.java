package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 互动快照。计数字段一律 int（Long 会被全局 Jackson 序列化成字符串，统计必须是 JSON number）。
 *
 * <p>四类投票与点赞 / 收藏均为全量计数（互动行保留口径，不排任何行）；近 7 天按 created_at 窗口。
 */
@Schema(description = "互动快照（仅 ADMIN）")
public record EngagementStatsResponse(

        @Schema(description = "回答投票数（t_answer_vote 全量）")
        int answerVotes,

        @Schema(description = "问题评论投票数（t_question_comment_vote 全量）")
        int questionCommentVotes,

        @Schema(description = "帖子评论投票数（t_comment_vote 全量）")
        int postCommentVotes,

        @Schema(description = "回答评论投票数（t_answer_comment_vote 全量）")
        int answerCommentVotes,

        @Schema(description = "四类投票合计（Java 侧求和）")
        int votesTotal,

        @Schema(description = "近 7 天四类投票合计（Java 侧合计）")
        int votesLast7d,

        @Schema(description = "帖子点赞数（t_post_like 全量）")
        int likes,

        @Schema(description = "近 7 天点赞数")
        int likesLast7d,

        @Schema(description = "帖子收藏数（t_post_favorite 全量）")
        int favorites,

        @Schema(description = "近 7 天收藏数")
        int favoritesLast7d
) {
}
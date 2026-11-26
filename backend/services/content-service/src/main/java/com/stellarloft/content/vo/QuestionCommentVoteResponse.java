package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import com.stellarloft.common.config.JacksonConfig;

/**
 * 问题评论投票结果响应。计数字段一律使用 {@code int}，避免 {@code JacksonConfig} 的 Long→String 规则影响数值序列化。
 */
@Schema(description = "问题评论投票结果")
public record QuestionCommentVoteResponse(

        @Schema(description = "当前用户的投票：UP / DOWN / NONE")
        String myVote,

        @Schema(description = "操作后的赞同数")
        int upvoteCount,

        @Schema(description = "操作后的反对数")
        int downvoteCount,

        @Schema(description = "得分 = 赞同 − 反对")
        int score
) {
}

package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import com.stellarloft.common.config.JacksonConfig;

/**
 * 回答投票结果。计数一律 int（JacksonConfig 会把 Long 序列化成字符串）。
 */
@Schema(description = "回答投票结果")
public record AnswerVoteResponse(

        @Schema(description = "当前用户的投票：UP / DOWN / NONE") String myVote,

        @Schema(description = "操作后的赞同数") int upvoteCount,

        @Schema(description = "操作后的反对数") int downvoteCount,

        @Schema(description = "得分 = 赞同 − 反对") int score) {
}

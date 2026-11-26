package com.stellarloft.content.vo;

import com.stellarloft.content.vo.PostAuthorResponse;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import com.stellarloft.common.util.TextSnippets;

/**
 * 待审回答队列项（审核运营轮次新增）。
 * title 用所属问题标题、excerpt 为回答正文前 120 字（TextSnippets.of）；
 * moderation 的 ReviewService 会把它映射成统一的 ReviewQueueItem。
 */
@Schema(description = "待审回答队列项")
public record AnswerReviewItem(

        @Schema(description = "回答 ID（字符串形式）")
        Long id,

        @Schema(description = "所属问题 ID")
        Long questionId,

        @Schema(description = "所属问题标题")
        String questionTitle,

        @Schema(description = "回答正文摘要（前 120 字）")
        String excerpt,

        @Schema(description = "回答者摘要")
        PostAuthorResponse author,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {
}

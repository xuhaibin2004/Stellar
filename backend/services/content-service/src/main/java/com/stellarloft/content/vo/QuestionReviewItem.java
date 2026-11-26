package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 待审问题队列项（审核运营轮次新增）。
 * moderation 的 ReviewService 会把它映射成统一的 ReviewQueueItem；
 * author 只带展示字段（不含 username），含角色供「版主只能审核 USER 的内容」前端禁用。
 */
@Schema(description = "待审问题队列项")
public record QuestionReviewItem(

        @Schema(description = "问题 ID（字符串形式）")
        Long id,

        @Schema(description = "标题")
        String title,

        @Schema(description = "摘要")
        String summary,

        @Schema(description = "所属板块名")
        String boardName,

        @Schema(description = "作者摘要（展示字段 + 角色）")
        Author author,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {

    @Schema(description = "待审内容作者摘要")
    public record Author(
            Long id,
            String nickname,
            String avatarUrl,
            String role
    ) {
    }
}

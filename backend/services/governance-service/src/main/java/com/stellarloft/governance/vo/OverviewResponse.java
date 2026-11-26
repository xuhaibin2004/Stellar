package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 总量卡片。字段一律 int（Long 会被全局 Jackson 序列化成字符串，统计必须是 JSON number）。
 */
@Schema(description = "统计总览")
public record OverviewResponse(

        @Schema(description = "用户总数")
        int users,

        @Schema(description = "已发布帖子数")
        int posts,

        @Schema(description = "已发布问题数")
        int questions,

        @Schema(description = "已发布回答数")
        int answers,

        @Schema(description = "评论数（含回复）")
        int comments,

        @Schema(description = "待处理举报数")
        int pendingReports,

        @Schema(description = "待审内容数（帖+问+答）")
        int pendingReviews,

        @Schema(description = "封禁中用户数")
        int bannedUsers,

        @Schema(description = "禁言中用户数")
        int mutedUsers
) {
}
package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "摘要分组")
public record NotificationDigestItemResponse(
        @Schema(description = "分组键：COMMENT / INTERACTION / QA / FOLLOW / MENTION / BADGE / "
                + "REVIEW / MODERATION / PUNISHMENT / REPORT / SYSTEM / OTHER")
        String groupKey,
        @Schema(description = "中文标签，如「评论与回复」") String label,
        @Schema(description = "该分组未读通知数") int count,
        @Schema(description = "该分组最近一条通知的文案快照") String sampleContent,
        @Schema(description = "最近一条通知的触发者；系统通知为 null", nullable = true) Long actorId,
        @Schema(description = "跳转帖子 ID", nullable = true) Long postId,
        @Schema(description = "定位评论 ID", nullable = true) Long commentId,
        @Schema(description = "跳转问题 ID", nullable = true) Long questionId,
        @Schema(description = "定位回答 ID", nullable = true) Long answerId,
        @Schema(description = "定位回答评论 ID", nullable = true) Long answerCommentId,
        @Schema(description = "定位问题评论 ID", nullable = true) Long questionCommentId,
        @Schema(description = "该分组最近一条通知时间") LocalDateTime latestAt,
        @Schema(description = "后端权威计算的分组样本站内相对跳转路径；每条分组快照仅代表窗口内最新一条未读样本通知的定位目标，"
                + "老快照行缺失 ID 时按剩余字段降级", nullable = true) String targetPath) {
}
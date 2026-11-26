package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 后台举报工单详情 / 列表项。
 *
 * <p>隐私口径：举报人、被举报作者、处理人只暴露 id / 昵称 / 头像（作者额外带 role，
 * 前端据此判断版主能否处置），<b>不含 username / email / phone</b>。
 */
@Schema(description = "后台举报工单")
public record AdminReportItem(

        @Schema(description = "举报工单 ID（字符串形式）")
        Long id,

        @Schema(description = "目标类型")
        String targetType,

        @Schema(description = "目标 ID")
        Long targetId,

        @Schema(description = "父内容 ID：评论→帖子，回答→问题", nullable = true)
        Long contextId,

        @Schema(description = "目标摘要快照", nullable = true)
        String targetTitle,

        @Schema(description = "被举报作者（含角色）", nullable = true)
        TargetAuthor targetAuthor,

        @Schema(description = "举报人")
        UserSummary reporter,

        @Schema(description = "举报原因")
        String reason,

        @Schema(description = "补充说明", nullable = true)
        String description,

        @Schema(description = "PENDING / ACCEPTED / REJECTED")
        String status,

        @Schema(description = "处理人", nullable = true)
        UserSummary handledBy,

        @Schema(description = "处理时间", nullable = true)
        LocalDateTime handledAt,

        @Schema(description = "处理备注", nullable = true)
        String handleNote,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {

    /** 举报人 / 处理人摘要（不含 username 与联系方式） */
    @Schema(description = "用户摘要")
    public record UserSummary(

            @Schema(description = "用户 ID（字符串形式）")
            Long id,

            @Schema(description = "昵称")
            String nickname,

            @Schema(description = "头像", nullable = true)
            String avatarUrl
    ) {
    }

    /** 被举报作者摘要：额外带 role，供前端判断「版主能否处置」 */
    @Schema(description = "被举报作者摘要")
    public record TargetAuthor(

            @Schema(description = "用户 ID（字符串形式）")
            Long id,

            @Schema(description = "昵称")
            String nickname,

            @Schema(description = "头像", nullable = true)
            String avatarUrl,

            @Schema(description = "角色：USER / MODERATOR / ADMIN")
            String role
    ) {
    }
}
package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 后台申诉队列项 / 详情基础字段。
 *
 * <p>隐私口径与 {@link AdminReportItem} 一致：申诉人与审理人只暴露 id / 昵称 / 头像，
 * <b>不含 username / email / phone</b>。
 */
@Schema(description = "后台申诉工单")
public record AdminAppealItem(

        @Schema(description = "申诉工单 ID（字符串形式）")
        Long id,

        @Schema(description = "申诉人")
        UserSummary applicant,

        @Schema(description = "申诉类型：USER_BAN / USER_MUTE / CONTENT_HIDE / CONTENT_REJECT / CONTENT_DELETE")
        String appealType,

        @Schema(description = "目标类型")
        String targetType,

        @Schema(description = "目标 ID")
        Long targetId,

        @Schema(description = "父内容 ID", nullable = true)
        Long contextId,

        @Schema(description = "目标摘要快照", nullable = true)
        String targetTitle,

        @Schema(description = "PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN")
        String status,

        @Schema(description = "联动恢复结果", nullable = true)
        String restorationStatus,

        @Schema(description = "审理人", nullable = true)
        UserSummary handledBy,

        @Schema(description = "审理完成时间", nullable = true)
        LocalDateTime handledAt,

        @Schema(description = "审理结论说明", nullable = true)
        String handleNote,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {

    /** 申诉人 / 审理人摘要（不含 username 与联系方式） */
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
}

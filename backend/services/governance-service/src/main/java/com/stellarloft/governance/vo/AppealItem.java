package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 我的申诉列表项：只暴露申诉人自己需要的信息（目标快照 + 审理结果），
 * 不含申诉人 ID（就是本人）与审理人身份。
 *
 * <p>{@code restorationStatus} 让用户知道「通过后到底恢复了没有」：
 * {@code MANUAL_REQUIRED} 表示原内容不做自动恢复，需要重新发布。
 */
@Schema(description = "我的申诉列表项")
public record AppealItem(

        @Schema(description = "申诉工单 ID（字符串形式）")
        Long id,

        @Schema(description = "申诉类型：USER_BAN / USER_MUTE / CONTENT_HIDE / CONTENT_REJECT / CONTENT_DELETE")
        String appealType,

        @Schema(description = "目标类型")
        String targetType,

        @Schema(description = "目标 ID")
        Long targetId,

        @Schema(description = "父内容 ID：评论→帖子，回答/问题评论→问题；其余 null", nullable = true)
        Long contextId,

        @Schema(description = "目标摘要快照（目标被删后仍可展示）", nullable = true)
        String targetTitle,

        @Schema(description = "申诉理由")
        String reason,

        @Schema(description = "举证：站内相对路径数组", nullable = true)
        List<String> evidenceUrls,

        @Schema(description = "PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN")
        String status,

        @Schema(description = "审理结论说明", nullable = true)
        String handleNote,

        @Schema(description = "联动恢复结果：NONE / RESTORED / ALREADY_RESTORED / MANUAL_REQUIRED / FAILED", nullable = true)
        String restorationStatus,

        @Schema(description = "审理完成时间", nullable = true)
        LocalDateTime handledAt,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {
}

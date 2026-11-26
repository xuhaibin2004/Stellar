package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 我的举报列表项：只暴露举报人自己需要的信息（目标快照 + 处理结果），
 * 不含举报人 ID（就是本人）与处理人身份。
 */
@Schema(description = "我的举报列表项")
public record ReportItem(

        @Schema(description = "举报工单 ID（字符串形式）")
        Long id,

        @Schema(description = "目标类型")
        String targetType,

        @Schema(description = "目标 ID")
        Long targetId,

        @Schema(description = "父内容 ID：评论→帖子，回答→问题；其余 null", nullable = true)
        Long contextId,

        @Schema(description = "目标摘要快照（目标被删后仍可展示）", nullable = true)
        String targetTitle,

        @Schema(description = "举报原因")
        String reason,

        @Schema(description = "补充说明", nullable = true)
        String description,

        @Schema(description = "PENDING / ACCEPTED / REJECTED")
        String status,

        @Schema(description = "处理备注", nullable = true)
        String handleNote,

        @Schema(description = "处理时间", nullable = true)
        LocalDateTime handledAt,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {
}
package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 我的申诉详情：比列表项多出「原处罚原因快照」——用户需要看到「当时为什么被处置」
 * 才能判断申诉是否被判得合理。
 *
 * <p>仅本人可读（非本人一律 404，防 ID 遍历）。
 */
@Schema(description = "我的申诉详情")
public record AppealDetailResponse(

        @Schema(description = "申诉工单 ID（字符串形式）")
        Long id,

        @Schema(description = "申诉类型")
        String appealType,

        @Schema(description = "目标类型")
        String targetType,

        @Schema(description = "目标 ID")
        Long targetId,

        @Schema(description = "父内容 ID", nullable = true)
        Long contextId,

        @Schema(description = "目标摘要快照", nullable = true)
        String targetTitle,

        @Schema(description = "原处罚 / 驳回原因快照", nullable = true)
        String originReason,

        @Schema(description = "申诉理由")
        String reason,

        @Schema(description = "举证：站内相对路径数组", nullable = true)
        List<String> evidenceUrls,

        @Schema(description = "PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN")
        String status,

        @Schema(description = "审理结论说明", nullable = true)
        String handleNote,

        @Schema(description = "联动恢复结果", nullable = true)
        String restorationStatus,

        @Schema(description = "审理完成时间", nullable = true)
        LocalDateTime handledAt,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {
}

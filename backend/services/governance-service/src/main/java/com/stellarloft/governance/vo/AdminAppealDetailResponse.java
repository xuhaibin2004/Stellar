package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 后台申诉详情：在列表项基础上补齐「判罚依据」与两个诚实标记。
 *
 * <ul>
 *   <li>{@code originLog}：原治理动作的快照（谁在什么时候因为什么处置了目标）。
 *       没有历史日志时为 null（历史数据早于治理日志落库）。</li>
 *   <li>{@code targetGone}：目标内容已被物理清理 / 已不可读——审核人据此判断
 *       「通过也修不好」，可直接驳回。</li>
 *   <li>{@code ownershipVerified}：<b>仅对 {@code CONTENT_DELETE} 有意义</b>。
 *       内容逻辑删除后 {@code adminRef} 读不到，无法强证明申诉人就是作者；
 *       此时为 {@code false}，审核人应据此更谨慎（详见设计 §2.4 的残余风险）。</li>
 * </ul>
 */
@Schema(description = "后台申诉详情")
public record AdminAppealDetailResponse(

        @Schema(description = "申诉工单 ID（字符串形式）")
        Long id,

        @Schema(description = "申诉人")
        AdminAppealItem.UserSummary applicant,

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

        @Schema(description = "申诉理由")
        String reason,

        @Schema(description = "举证：站内相对路径数组", nullable = true)
        List<String> evidenceUrls,

        @Schema(description = "PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN")
        String status,

        @Schema(description = "联动恢复结果", nullable = true)
        String restorationStatus,

        @Schema(description = "原治理动作快照", nullable = true)
        OriginLog originLog,

        @Schema(description = "归属已强校验（CONTENT_DELETE 目标已删除时为 false）")
        boolean ownershipVerified,

        @Schema(description = "目标已不存在 / 不可读")
        boolean targetGone,

        @Schema(description = "审理人", nullable = true)
        AdminAppealItem.UserSummary handledBy,

        @Schema(description = "审理完成时间", nullable = true)
        LocalDateTime handledAt,

        @Schema(description = "审理结论说明", nullable = true)
        String handleNote,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {

    /** 原治理动作快照（提交时已落库，不反查业务表） */
    @Schema(description = "原治理动作快照")
    public record OriginLog(

            @Schema(description = "治理日志 ID", nullable = true)
            Long logId,

            @Schema(description = "原处置 / 处罚操作人 ID", nullable = true)
            Long operatorId,

            @Schema(description = "原处罚 / 驳回原因", nullable = true)
            String reason
    ) {
    }
}

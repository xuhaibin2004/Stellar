package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 待审队列统一项：moderation 把三个模块各自的 ReviewItem 映射成同一形状，
 * 前端三个 Tab 复用同一列表渲染（队列按类型分页，不做跨表 UNION 合并分页）。
 * targetId 为 Long（Jackson 全局转字符串）。
 */
@Schema(description = "待审队列项")
public record ReviewQueueItem(

        @Schema(description = "目标类型：POST / QUESTION / ANSWER")
        String targetType,

        @Schema(description = "目标 ID（字符串形式）")
        Long targetId,

        @Schema(description = "标题（回答为所属问题标题）")
        String title,

        @Schema(description = "摘要（回答为正文前 120 字）")
        String excerpt,

        @Schema(description = "作者摘要（展示字段 + 角色）")
        AdminReportItem.TargetAuthor author,

        @Schema(description = "提交时间")
        LocalDateTime createdAt
) {
}
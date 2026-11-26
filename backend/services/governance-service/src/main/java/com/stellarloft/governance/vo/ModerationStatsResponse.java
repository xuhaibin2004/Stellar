package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 治理数据统计：举报状态分布 + 近 7 天治理动作数 + 当前生效处罚数。
 */
@Schema(description = "治理数据统计")
public record ModerationStatsResponse(

        @Schema(description = "举报总数")
        int reportsTotal,

        @Schema(description = "待处理举报")
        int pending,

        @Schema(description = "已受理举报")
        int accepted,

        @Schema(description = "未通过举报")
        int rejected,

        @Schema(description = "近 7 天治理动作数")
        int actionsLast7d,

        @Schema(description = "生效封禁数（含永久）")
        int activeBans,

        @Schema(description = "生效禁言数")
        int activeMutes
) {
}
package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 问答质量统计。比率为 Double 保留一位小数（total=0 时为 0.0，不报错）；
 * 平均首答时长无数据为 null（前端显示「—」）。
 */
@Schema(description = "问答质量统计")
public record QaStatsResponse(

        @Schema(description = "已发布问题总数")
        int total,

        @Schema(description = "有回答的问题数")
        int answered,

        @Schema(description = "已解决的问题数")
        int solved,

        @Schema(description = "回答总数（可见口径）")
        int answerTotal,

        @Schema(description = "回答率（%）")
        Double answerRate,

        @Schema(description = "解决率（%）")
        Double solvedRate,

        @Schema(description = "平均每问回答数")
        Double avgAnswersPerQuestion,

        @Schema(description = "平均首答时长（分钟）；无数据 null", nullable = true)
        Integer avgFirstAnswerMinutes
) {
}
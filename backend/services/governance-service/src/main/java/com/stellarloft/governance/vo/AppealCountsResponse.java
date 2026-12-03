package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * 后台申诉角标计数。
 *
 * <p>{@code total} 与 {@code byType} 统计的都是<b>待审（PENDING）</b>口径：
 * 后台角标要回答的是「还有多少条没处理」，历史总量对运营没有行动价值。
 *
 * <p>用 6 次 {@code selectCount} 而不是 {@code GROUP BY}：H2 的
 * {@code DATABASE_TO_LOWER=TRUE} 会把 {@code GROUP BY} 的列别名折成小写，
 * {@code List<Map<String,Object>>} 的键名在 MySQL / H2 之间不一致；后台角标是低频接口，
 * 6 次索引计数完全可接受。
 */
@Schema(description = "后台申诉角标计数")
public record AppealCountsResponse(

        @Schema(description = "待审总数")
        int total,

        @Schema(description = "按申诉类型分组的待审数：key = appealType")
        Map<String, Integer> byType
) {
}

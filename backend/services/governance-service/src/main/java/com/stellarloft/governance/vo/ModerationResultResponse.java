package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 内容处置后的最新简要状态（200 返回，前端据此即时回填按钮态）。
 *
 * <p>回答只有 status 有意义，三个标志位为 null；删除动作返回 204，不用本结构。
 */
@Schema(description = "内容处置结果")
public record ModerationResultResponse(

        @Schema(description = "目标类型：POST / QUESTION / ANSWER")
        String targetType,

        @Schema(description = "目标 ID（字符串形式）")
        Long targetId,

        @Schema(description = "最新状态：PUBLISHED / DRAFT / HIDDEN")
        String status,

        @Schema(description = "是否置顶（回答为 null）", nullable = true)
        Boolean isPinned,

        @Schema(description = "是否加精（回答为 null）", nullable = true)
        Boolean isFeatured,

        @Schema(description = "是否锁定（回答为 null）", nullable = true)
        Boolean isLocked
) {
}
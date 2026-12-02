package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 批量操作的目标键：目标类型 + 目标 ID（批量审核 / 批量处置共用）。
 */
@Schema(description = "批量操作目标键")
public record TargetKey(

        @Schema(description = "目标类型")
        @NotBlank(message = "targetType 不能为空")
        String targetType,

        @Schema(description = "目标 ID")
        @NotNull(message = "targetId 不能为空")
        @Positive(message = "targetId 必须为正数")
        Long targetId
) {
}

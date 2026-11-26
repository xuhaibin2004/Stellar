package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 标签合并请求：source 的全部内容并入 target，source 被物理删除（破坏性操作，前端二次确认）。
 */
@Schema(description = "标签合并请求")
public record TagMergeRequest(

        @Schema(description = "源标签 ID（将被删除）")
        @NotNull(message = "源标签不能为空")
        @Positive(message = "源标签 ID 不合法")
        Long sourceTagId,

        @Schema(description = "目标标签 ID（保留）")
        @NotNull(message = "目标标签不能为空")
        @Positive(message = "目标标签 ID 不合法")
        Long targetTagId
) {
}
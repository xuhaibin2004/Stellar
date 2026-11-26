package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 板块编辑请求：不接收 slug（创建后不可改，保证 URL 稳定）。
 */
@Schema(description = "板块编辑请求")
public record BoardUpdateRequest(

        @Schema(description = "展示名（2-20 字符）")
        @NotBlank(message = "名称不能为空")
        @Size(max = 20, message = "名称最多 20 个字符")
        String name,

        @Schema(description = "板块简介（≤255 字符）", nullable = true)
        @Size(max = 255, message = "简介最多 255 个字符")
        String description,

        @Schema(description = "排序值 0-999（不传默认 100）", nullable = true)
        Integer sortOrder
) {
}
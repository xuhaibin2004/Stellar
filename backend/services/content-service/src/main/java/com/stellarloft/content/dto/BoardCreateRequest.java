package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 板块创建请求（仅 ADMIN）。slug 创建后不可改（URL 稳定性）。
 */
@Schema(description = "板块创建请求")
public record BoardCreateRequest(

        @Schema(description = "URL 标识：小写字母/数字开头，仅小写字母、数字、连字符，2-31 位")
        @NotBlank(message = "slug 不能为空")
        @Pattern(regexp = "^[a-z0-9][a-z0-9-]{1,30}$", message = "slug 须为小写字母/数字开头，仅含小写字母、数字、连字符，2-31 位")
        String slug,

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
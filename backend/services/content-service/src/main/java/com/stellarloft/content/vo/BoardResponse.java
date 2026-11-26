package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 板块响应。
 */
@Schema(description = "板块")
public record BoardResponse(

        @Schema(description = "板块 ID（字符串形式）")
        Long id,

        @Schema(description = "URL 标识")
        String slug,

        @Schema(description = "展示名")
        String name,

        @Schema(description = "板块简介", nullable = true)
        String description,

        @Schema(description = "排序值（升序展示）")
        Integer sortOrder,

        @Schema(description = "已发布帖子数")
        Integer postCount,

        @Schema(description = "已发布问题数（问答域轮次新增）")
        Integer questionCount,

        @Schema(description = "是否启用（停用板块前台不可见、新内容不可选；审核运营轮次新增）")
        Boolean active
) {
}
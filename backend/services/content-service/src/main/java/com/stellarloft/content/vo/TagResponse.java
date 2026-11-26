package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 标签响应。
 */
@Schema(description = "标签")
public record TagResponse(

        @Schema(description = "标签 ID（字符串形式）")
        Long id,

        @Schema(description = "标签名")
        String name,

        @Schema(description = "关联已发布帖子数")
        Integer postCount,

        @Schema(description = "关联已发布问题数（问答域轮次新增）")
        Integer questionCount
) {
}
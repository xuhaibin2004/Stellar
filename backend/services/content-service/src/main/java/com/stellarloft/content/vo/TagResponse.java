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
        Integer questionCount,

        @Schema(description = "是否启用（停用标签不出现在热门与联想，既有内容与旧链接仍可访问；标签治理轮次新增）")
        Boolean active,

        @Schema(description = "标签简介（管理员维护，可空；标签治理轮次新增）", nullable = true)
        String description,

        @Schema(description = "关注人数（标签关注轮次新增）")
        Integer followerCount,

        @Schema(description = "当前查看者是否已关注：仅 GET /api/tags/{id} 在登录时计算，游客与列表类接口为 null",
                nullable = true)
        Boolean following
) {
}

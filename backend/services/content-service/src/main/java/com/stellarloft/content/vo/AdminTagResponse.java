package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 后台标签响应（标签治理轮次新增）：在 {@link TagResponse} 的基础上补别名、简介与时间戳。
 *
 * <p>别名由后台分页一次性批量加载（禁止 N+1），顺序为「按 ID 升序」。
 */
@Schema(description = "后台标签（含别名）")
public record AdminTagResponse(

        @Schema(description = "标签 ID（字符串形式）")
        Long id,

        @Schema(description = "标签名")
        String name,

        @Schema(description = "标签简介（可空）", nullable = true)
        String description,

        @Schema(description = "关联已发布帖子数")
        Integer postCount,

        @Schema(description = "关联已发布问题数")
        Integer questionCount,

        @Schema(description = "是否启用")
        Boolean active,

        @Schema(description = "别名列表，永远返回数组")
        List<TagAliasItem> aliases,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "更新时间")
        LocalDateTime updatedAt
) {
}

package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 标签别名项（后台标签治理用）。
 */
@Schema(description = "标签别名")
public record TagAliasItem(

        @Schema(description = "别名 ID（字符串形式）")
        Long id,

        @Schema(description = "别名")
        String alias,

        @Schema(description = "来源：MANUAL（管理员添加）/ MERGE（合并时由源标签名自动生成）")
        String source,

        @Schema(description = "source=MERGE 时被合并掉的源标签 ID（旧链接溯源用）", nullable = true)
        Long mergedFromTagId,

        @Schema(description = "创建时间")
        LocalDateTime createdAt
) {
}

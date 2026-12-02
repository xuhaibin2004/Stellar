package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 后台敏感词词条项（仅 ADMIN 可见）。
 *
 * <p>同时带 {@code word}（录入原文）与 {@code normalizedWord}（归一化形态）：后台排查
 * 「为什么这个词拦不住」时，需要一眼看出原文归一化后到底长什么样（例如全角、零宽被剥掉）。
 * 这个对象只在 ADMIN 接口出站，<b>绝不用于下发给业务服务的快照</b>——那边只发
 * {@code SensitiveWordEntry}（归一化词 + 匹配模式）。
 */
@Schema(description = "后台敏感词词条项")
public record AdminSensitiveWordItem(

        @Schema(description = "词条 ID")
        Long id,

        @Schema(description = "管理员录入原文")
        String word,

        @Schema(description = "归一化词条（NFKC + 去零宽 + 小写），唯一键与匹配都以它为准")
        String normalizedWord,

        @Schema(description = "分类：ABUSE / PORNOGRAPHY / ILLEGAL / ADVERTISEMENT / SPAM / OTHER")
        String category,

        @Schema(description = "匹配模式：CONTAINS / WHOLE_WORD")
        String matchMode,

        @Schema(description = "是否启用")
        Boolean active,

        @Schema(description = "来源：MANUAL / IMPORT")
        String source,

        @Schema(description = "管理员备注", nullable = true)
        String remark,

        @Schema(description = "创建管理员 ID")
        Long createdBy,

        @Schema(description = "最近修改管理员 ID")
        Long updatedBy,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "更新时间")
        LocalDateTime updatedAt
) {
}

package com.stellarloft.governance.dto;

import com.stellarloft.moderation.api.SensitiveWordConstants;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量导入请求（单事务、单版本号、单条审计、单次广播）。
 *
 * <p><b>{@code skipDuplicates} 的两档语义</b>：
 * <ul>
 *   <li>{@code true}（默认）：已存在的词条计入 {@code skipped}，其余正常导入；</li>
 *   <li>{@code false}：只要有一条撞唯一键，<b>整批拒绝</b> {@code 409/20007}，一行都不写。</li>
 * </ul>
 * 无论哪一档，只要有一条词条本身不合法（空白 / 超长），整批就 {@code 400/10001}——
 * 「部分成功」会让管理员无法判断到底哪些词进去了。
 */
@Schema(description = "批量导入请求")
public record SensitiveWordBatchImportRequest(

        @Schema(description = "词条列表（1..500 条，批内按归一化去重）")
        @NotEmpty(message = "词条列表不能为空")
        @Size(max = SensitiveWordConstants.MAX_BATCH_IMPORT, message = "单次最多导入 500 条")
        List<String> words,

        @Schema(description = "统一分类（默认 OTHER）")
        String category,

        @Schema(description = "统一匹配模式（默认 CONTAINS）")
        String matchMode,

        @Schema(description = "是否跳过已存在的词条（默认 true；false 时整批拒绝）")
        Boolean skipDuplicates,

        @Schema(description = "统一备注（≤200）")
        @Size(max = SensitiveWordConstants.MAX_REMARK_LENGTH, message = "备注最多 200 个字符")
        String remark
) {
}

package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 批量导入结果。
 *
 * <p>三个计数满足 {@code submitted = imported + skipped + 批内重复}，其中批内重复
 * （同一批里大小写/全半角变体）被归一化去重吃掉，既不计入 {@code imported} 也不计入
 * {@code skipped}——它不是「库里已有」，而是「这一批自己重复了」。
 *
 * <p>{@code version} 是本次导入后的词库版本号；{@code imported = 0} 时不递增版本，
 * 该字段回显当前版本。
 */
@Schema(description = "批量导入结果")
public record SensitiveWordBatchImportResponse(

        @Schema(description = "提交条数")
        int submitted,

        @Schema(description = "实际导入条数")
        int imported,

        @Schema(description = "因已存在而跳过条数")
        int skipped,

        @Schema(description = "导入后的词库版本号（imported=0 时为当前版本）")
        long version
) {
}

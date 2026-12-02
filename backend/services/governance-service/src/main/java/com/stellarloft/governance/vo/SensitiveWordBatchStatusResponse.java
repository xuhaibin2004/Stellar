package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 批量启停结果。
 *
 * <p>{@code updated} 只计<b>状态真正翻转</b>的行：已是目标状态、或 id 已被同事删掉的，
 * 都不计入。因此 {@code updated = 0} 表示「本轮无需变更」，此时版本号不递增、
 * 审计不写、广播不发——重复点两次「批量下线」不会在审计里留下两条记录。
 */
@Schema(description = "批量启停结果")
public record SensitiveWordBatchStatusResponse(

        @Schema(description = "请求条数（已去重）")
        int requested,

        @Schema(description = "实际翻转状态条数")
        int updated,

        @Schema(description = "操作后的词库版本号（updated=0 时为当前版本）")
        long version
) {
}

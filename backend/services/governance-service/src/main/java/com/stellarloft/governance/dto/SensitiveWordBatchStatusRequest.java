package com.stellarloft.governance.dto;

import com.stellarloft.moderation.api.SensitiveWordConstants;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量启停请求。
 *
 * <p>{@code active} 必填：批量端点的两档语义必须显式指定，不能靠缺省值猜。
 * 不存在的 id 会被静默跳过（{@code updated} 只计真正翻转状态的行），
 * 这样「批量下线 20 条，其中 1 条已被同事删掉」不会让整批失败。
 */
@Schema(description = "批量启停请求")
public record SensitiveWordBatchStatusRequest(

        @Schema(description = "词条 ID 列表（1..200 个）")
        @NotEmpty(message = "ID 列表不能为空")
        @Size(max = SensitiveWordConstants.MAX_BATCH_STATUS, message = "单次最多操作 200 个词条")
        List<Long> ids,

        @Schema(description = "目标状态：true 启用 / false 停用")
        @NotNull(message = "请指定目标状态")
        Boolean active,

        @Schema(description = "操作原因（写进审计 detail，≤200）")
        @Size(max = SensitiveWordConstants.MAX_REMARK_LENGTH, message = "原因最多 200 个字符")
        String reason
) {
}

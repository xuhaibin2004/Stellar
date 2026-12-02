package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量内容处置请求：action 与目标类型的能力矩阵在 Service 侧 fail-fast 校验。
 */
@Schema(description = "批量内容处置请求")
public record BatchModerationRequest(

        @Schema(description = "处置动作：HIDE / UNHIDE / LOCK / UNLOCK / PIN / UNPIN / FEATURE / UNFEATURE / DELETE")
        @NotBlank(message = "action 不能为空")
        String action,

        @Schema(description = "处置目标（≤50）")
        @NotEmpty(message = "items 不能为空")
        @Size(max = 50, message = "单次最多批量处置 50 个目标")
        @Valid
        List<TargetKey> items,

        @Schema(description = "处置原因，≤500 字符", nullable = true)
        @Size(max = 500, message = "处置原因最多 500 个字符")
        String reason,

        @Schema(description = "HIDE / DELETE 成功后是否自动收敛同目标 PENDING 举报，默认 true", nullable = true)
        Boolean convergePendingReports
) {
}

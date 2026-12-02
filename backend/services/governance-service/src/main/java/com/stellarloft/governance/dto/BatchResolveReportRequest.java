package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量处理举报请求（治理运营轮次新增）：≤50 条，整批统一 ACCEPTED / REJECTED。
 *
 * <p>批内前序工单的自动收敛覆盖后项时不报 409，由服务侧记 CONVERGED 结果
 * （见 {@link com.stellarloft.governance.dto.BatchItemOutcome}）。
 */
@Schema(description = "批量处理举报请求")
public record BatchResolveReportRequest(

        @Schema(description = "举报工单 ID（≤50）")
        @NotEmpty(message = "reportIds 不能为空")
        @Size(max = 50, message = "单次最多批量处理 50 条举报")
        List<@NotNull(message = "reportId 不能为空") @Positive(message = "reportId 必须为正数") Long> reportIds,

        @Schema(description = "处理结果：ACCEPTED / REJECTED（整批统一）")
        @NotBlank(message = "处理结果不能为空")
        @Size(max = 16, message = "处理结果不合法")
        String result,

        @Schema(description = "处理备注，≤500 字符", nullable = true)
        @Size(max = 500, message = "处理备注最多 500 个字符")
        String note,

        @Schema(description = "是否自动收敛同目标其余 PENDING 举报（默认 true）", nullable = true)
        Boolean convergeSameTarget) {
}

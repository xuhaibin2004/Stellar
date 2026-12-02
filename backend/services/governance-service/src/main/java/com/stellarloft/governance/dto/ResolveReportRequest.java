package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 处理举报请求。result 只允许 ACCEPTED / REJECTED（Service 校验）。
 *
 * <p>治理运营轮次新增：{@code convergeSameTarget}（同目标 PENDING 举报自动收敛，
 * 默认 true）与 {@code targetAction}（受理时的可选目标处置动作，仅 ACCEPTED 生效）。
 */
@Schema(description = "处理举报请求")
public record ResolveReportRequest(

        @Schema(description = "处理结果：ACCEPTED（受理）/ REJECTED（驳回）")
        @NotBlank(message = "处理结果不能为空")
        @Size(max = 16, message = "处理结果不合法")
        String result,

        @Schema(description = "处理备注，≤500 字符", nullable = true)
        @Size(max = 500, message = "处理备注最多 500 个字符")
        String note,

        @Schema(description = "是否自动收敛同目标其余 PENDING 举报（默认 true）", nullable = true)
        Boolean convergeSameTarget,

        @Schema(description = "受理时的可选目标处置动作：NONE(默认) / HIDE / DELETE；仅 ACCEPTED 生效", nullable = true)
        String targetAction
) {
    /** 兼容旧调用方：默认收敛同目标（convergeSameTarget=true），不做目标处置 */
    public ResolveReportRequest(String result, String note) {
        this(result, note, Boolean.TRUE, null);
    }
}

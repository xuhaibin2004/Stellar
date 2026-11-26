package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 处理举报请求。result 只允许 ACCEPTED / REJECTED（Service 校验）。
 */
@Schema(description = "处理举报请求")
public record ResolveReportRequest(

        @Schema(description = "处理结果：ACCEPTED（受理）/ REJECTED（驳回）")
        @NotBlank(message = "处理结果不能为空")
        @Size(max = 16, message = "处理结果不合法")
        String result,

        @Schema(description = "处理备注，≤500 字符", nullable = true)
        @Size(max = 500, message = "处理备注最多 500 个字符")
        String note
) {
}
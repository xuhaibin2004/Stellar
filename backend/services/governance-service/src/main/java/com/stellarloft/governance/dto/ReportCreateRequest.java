package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 提交举报请求。targetType / reason 的枚举合法性由 Service 校验（给出中文错误信息）。
 */
@Schema(description = "提交举报请求")
public record ReportCreateRequest(

        @Schema(description = "目标类型：POST / COMMENT / QUESTION / ANSWER / USER / MESSAGE / ANSWER_COMMENT")
        @NotBlank(message = "目标类型不能为空")
        @Size(max = 16, message = "目标类型不合法")
        String targetType,

        @Schema(description = "目标 ID（字符串形式）")
        @NotNull(message = "目标 ID 不能为空")
        @Positive(message = "目标 ID 不合法")
        Long targetId,

        @Schema(description = "原因：SPAM / ADVERTISEMENT / ABUSE / PORNOGRAPHY / ILLEGAL / OTHER")
        @NotBlank(message = "举报原因不能为空")
        @Size(max = 24, message = "举报原因不合法")
        String reason,

        @Schema(description = "补充说明，≤500 字符", nullable = true)
        @Size(max = 500, message = "补充说明最多 500 个字符")
        String description
) {
}
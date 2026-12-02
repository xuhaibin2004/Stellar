package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 管理员试词请求（调词调优用）。
 *
 * <p><b>这是只读诊断，不是投稿</b>：样本绝不落库、绝不写系统日志。管理员往往会粘贴真实
 * 违规样本进来验证词库覆盖度，一旦进日志就等于把违规内容（和用户原文）写进了日志文件。
 * 因此服务层对这个入口不记任何 INFO / DEBUG，指标也不带样本。
 */
@Schema(description = "管理员试词请求")
public record SensitiveWordDryRunRequest(

        @Schema(description = "待测文本（1..5000 字符）")
        @NotBlank(message = "待测文本不能为空")
        @Size(max = 5000, message = "待测文本最多 5000 个字符")
        String text
) {
}

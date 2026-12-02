package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量审核请求：decision 只允许 APPROVE / REJECT（Service 校验），最多 50 个待审目标。
 */
@Schema(description = "批量审核请求")
public record BatchReviewRequest(

        @Schema(description = "审核决定：APPROVE / REJECT")
        @NotBlank(message = "decision 不能为空")
        String decision,

        @Schema(description = "待审目标（≤50）")
        @NotEmpty(message = "items 不能为空")
        @Size(max = 50, message = "单次最多批量审核 50 个目标")
        @Valid
        List<TargetKey> items,

        @Schema(description = "审核备注，≤255 字符；REJECT 时必填", nullable = true)
        @Size(max = 255, message = "审核备注最多 255 个字符")
        String note
) {
}

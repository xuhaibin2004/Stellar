package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 申诉审理请求。{@code decision} 只允许 {@code APPROVE} / {@code REJECT}（Service 校验）；
 * {@code REJECT} 时 {@code handleNote} 必填 1–255 字，{@code APPROVE} 时可空。
 */
@Schema(description = "申诉审理请求")
public record ResolveAppealRequest(

        @Schema(description = "审理结论：APPROVE（通过并联动恢复）/ REJECT（驳回）")
        @NotBlank(message = "审理结论不能为空")
        @Size(max = 16, message = "审理结论不合法")
        String decision,

        @Schema(description = "审理结论说明（驳回必填，1-255 字）", nullable = true)
        @Size(max = 255, message = "审理备注最多 255 个字符")
        String handleNote
) {
}

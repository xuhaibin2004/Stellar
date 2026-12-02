package com.stellarloft.governance.dto;

import com.stellarloft.moderation.api.SensitiveWordConstants;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 停用词条的可选说明（写进审计 {@code detail} 的 {@code reason=}）。
 *
 * <p>整段 body 可以缺省：停用是运维高频动作，不该因为少传一个说明就失败。
 */
@Schema(description = "停用词条请求（可省略）")
public record SensitiveWordDeactivateRequest(

        @Schema(description = "停用原因（误杀反馈 / 工单号等，≤200）")
        @Size(max = SensitiveWordConstants.MAX_REMARK_LENGTH, message = "原因最多 200 个字符")
        String reason
) {
}

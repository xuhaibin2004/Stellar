package com.stellarloft.governance.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 审核通过 / 驳回的请求体。
 * 通过时 note 可选（≤255，写入审计日志）；驳回时 note 必填（1-255，作者可见）。
 */
@Schema(description = "审核通过/驳回请求")
public record ReviewResolveRequest(

        @Schema(description = "备注 / 驳回原因（驳回必填 1-255；通过可选）", nullable = true)
        @Size(max = 255, message = "备注最多 255 个字符")
        String note
) {
}
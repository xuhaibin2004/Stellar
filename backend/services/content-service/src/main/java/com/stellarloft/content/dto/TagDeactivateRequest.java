package com.stellarloft.content.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * 后台停用标签请求（标签治理轮次新增）：{@code reason} 只写进审计 detail，不回显给前台。
 */
@Schema(description = "后台停用标签请求")
public record TagDeactivateRequest(

        @Schema(description = "停用原因（≤200 字符，可空；仅写入治理日志）", nullable = true)
        @Size(max = 200, message = "停用原因最多 200 个字符")
        String reason
) {
}

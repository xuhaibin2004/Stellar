package com.stellarloft.mail.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 手工解除结果（197）：成功恒为 true（行不存在走 404/20004，不返回 200 + released=false）。
 */
@Schema(description = "抑制解除结果")
public record SuppressionReleaseResponse(

        @Schema(description = "是否已解除")
        boolean released
) {
}
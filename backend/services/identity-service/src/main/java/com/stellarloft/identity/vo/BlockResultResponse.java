package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 拉黑 / 解除拉黑结果。
 */
@Schema(description = "拉黑结果")
public record BlockResultResponse(

        @Schema(description = "当前是否已拉黑")
        Boolean blocked
) {
}
package com.stellarloft.mail.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/** 测试邮件入队结果（接口 137）：只表示「已入队」，投递是异步的。 */
@Schema(description = "测试邮件入队结果")
public record EmailTestResponse(
        @Schema(description = "是否已入队（异步投递）") boolean queued) {
}
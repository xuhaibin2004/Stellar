package com.stellarloft.mail.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 退订结果（接口 139）。
 *
 * <p>失败仍是 HTTP 200 + unsubscribed=false + reason：INVALID / EXPIRED / USED。
 * 不用 404 是为了让退订页能直接展示「链接已失效」，而不是被拦截器弹成错误。
 */
@Schema(description = "退订结果")
public record EmailUnsubscribeResponse(
        @Schema(description = "是否退订成功") boolean unsubscribed,
        @Schema(description = "token 对应类别", nullable = true) String category,
        @Schema(description = "实际范围：CATEGORY / ALL", nullable = true) String scope,
        @Schema(description = "失败原因：INVALID / EXPIRED / USED；成功为 null", nullable = true) String reason) {
}
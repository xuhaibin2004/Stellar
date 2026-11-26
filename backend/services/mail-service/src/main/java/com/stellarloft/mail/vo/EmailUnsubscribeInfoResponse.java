package com.stellarloft.mail.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 退订信息（接口 138，公开）。
 *
 * <p>无效 / 过期 / 已用都返回 valid=false，不返回 404 —— 「链接失效」是用户可预期状态，
 * 前端据此展示提示而不是弹错误。邮箱只给脱敏值。
 */
@Schema(description = "退订信息（公开；无效 / 过期 / 已用都 valid=false）")
public record EmailUnsubscribeInfoResponse(
        @Schema(description = "token 是否可用") boolean valid,
        @Schema(description = "类别：COMMENT / MENTION / QA / FOLLOW", nullable = true) String category,
        @Schema(description = "类别中文", nullable = true) String categoryLabel,
        @Schema(description = "脱敏邮箱，如 d***@example.com", nullable = true) String emailMasked,
        @Schema(description = "是否已使用") boolean alreadyUsed) {
}
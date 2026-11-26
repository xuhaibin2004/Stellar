package com.stellarloft.notification.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 通知偏好响应：只有六个可配置开关。
 * 治理与安全类通知（举报结果 / 内容处置 / 账号处罚与解封 / 审核结果 / 系统）始终开启，不在响应体内。
 */
@Schema(description = "通知偏好（无行时六项全为 true）")
public record NotificationPreferenceResponse(
        @Schema(description = "@提醒") boolean mentionEnabled,
        @Schema(description = "评论与回复") boolean commentEnabled,
        @Schema(description = "点赞与收藏") boolean interactionEnabled,
        @Schema(description = "关注") boolean followEnabled,
        @Schema(description = "问答（被回答 / 被采纳）") boolean qaEnabled,
        @Schema(description = "徽章") boolean badgeEnabled
) {
}
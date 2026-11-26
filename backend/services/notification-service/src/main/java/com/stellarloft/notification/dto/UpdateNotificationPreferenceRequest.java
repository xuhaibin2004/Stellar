package com.stellarloft.notification.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * 更新通知偏好：六个字段全部必填，全量覆盖（不是 PATCH 语义）。
 */
@Schema(description = "更新通知偏好（六项全量覆盖）")
public record UpdateNotificationPreferenceRequest(
        @NotNull(message = "mentionEnabled 不能为空") @Schema(description = "@提醒")
        Boolean mentionEnabled,

        @NotNull(message = "commentEnabled 不能为空") @Schema(description = "评论与回复")
        Boolean commentEnabled,

        @NotNull(message = "interactionEnabled 不能为空") @Schema(description = "点赞与收藏")
        Boolean interactionEnabled,

        @NotNull(message = "followEnabled 不能为空") @Schema(description = "关注")
        Boolean followEnabled,

        @NotNull(message = "qaEnabled 不能为空") @Schema(description = "问答")
        Boolean qaEnabled,

        @NotNull(message = "badgeEnabled 不能为空") @Schema(description = "徽章")
        Boolean badgeEnabled
) {
}
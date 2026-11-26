package com.stellarloft.moderation.api;

/**
 * 服务间处置标志位请求（{@code POST /internal/moderation/targets/{targetType}/{targetId}/flag}）。
 */
public record TargetFlagRequest(
        ModerationTargetHandler.Flag flag,
        boolean value
) {
}

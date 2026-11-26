package com.stellarloft.moderation.api;

/**
 * 服务间审核驳回请求（{@code POST /internal/moderation/targets/{targetType}/{targetId}/reviews/reject}）。
 */
public record TargetRejectRequest(
        String note
) {
}

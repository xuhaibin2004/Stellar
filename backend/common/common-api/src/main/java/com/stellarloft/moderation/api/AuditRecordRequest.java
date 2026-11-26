package com.stellarloft.moderation.api;

/**
 * 服务间治理审计写入请求（{@code POST /internal/moderation/audit}）。
 */
public record AuditRecordRequest(
        Long operatorId,
        String action,
        String targetType,
        Long targetId,
        String detail
) {
}

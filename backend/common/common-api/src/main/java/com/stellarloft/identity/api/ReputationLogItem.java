package com.stellarloft.identity.api;

import java.time.LocalDateTime;

/**
 * 声望明细项。delta 为受 0 下限截断后的<b>实际值</b>（正负皆可）；
 * target 为前端跳转用，可能为空（无目标的动作或目标已无独立页面）。
 */
public record ReputationLogItem(
        Long id,
        String action,
        String label,
        Integer delta,
        String targetType,
        Long targetId,
        LocalDateTime createdAt
) {
}

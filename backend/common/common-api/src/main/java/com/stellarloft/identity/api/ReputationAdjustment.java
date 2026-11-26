package com.stellarloft.identity.api;

/**
 * 注销时对其他用户的声望修正。{@code action} 为 {@code ReputationAction} 枚举名；
 * 名义值由 identity 侧按枚举解释，避免 content-service 复制声望常量。
 */
public record ReputationAdjustment(
        Long userId,
        String action,
        String targetType,
        Long targetId
) {
}

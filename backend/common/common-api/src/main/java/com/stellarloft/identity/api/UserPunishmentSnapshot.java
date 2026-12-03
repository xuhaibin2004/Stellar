package com.stellarloft.identity.api;

import java.time.LocalDateTime;

/**
 * 用户实时处罚状态快照（{@code GET /internal/users/{userId}/punishment-status}）。
 *
 * <p>供 governance-service 审理 {@code USER_MUTE} / {@code USER_BAN} 申诉时实时查询，
 * 不走读缓存，查询前先执行一次到期懒性检查，确保 status / bannedUntil / mutedUntil 为最新值。
 */
public record UserPunishmentSnapshot(
        Long userId,
        String status,
        LocalDateTime bannedUntil,
        LocalDateTime mutedUntil,
        String punishReason
) {
}

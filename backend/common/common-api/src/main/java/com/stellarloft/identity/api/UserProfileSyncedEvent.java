package com.stellarloft.identity.api;

/**
 * 用户资料投影同步事件（identity → content 的 Outbox 载荷）。
 *
 * <p>只在用户「可见性相关」字段变化时产生：创建、昵称 / 头像更新、角色变更、
 * 封禁 / 解封（含到期自动解封）、停用 / 启用、注销。
 *
 * <p>{@code version} 单调递增（毫秒时间戳 + 进程内自增兜底），content 侧按
 * {@code version} 做防乱序覆盖；{@code deleted} 为 true 表示账号已注销。
 */
public record UserProfileSyncedEvent(
        Long userId,
        String username,
        String nickname,
        String avatarUrl,
        String role,
        String status,
        boolean deleted,
        long version
) {
}

package com.stellarloft.identity.api;

import java.time.LocalDateTime;

/**
 * 后台用户列表项（治理域轮次新增）。
 *
 * <p>由 user 模块承载而不是 moderation：数据与状态机都在 t_user，
 * moderation 只做编排（审计 + 通知），避免 user 反向依赖治理模块。
 *
 * <p><b>不含 email / phone</b>：后台列表只暴露治理必需字段。
 */
public record AdminUserItem(
        Long id,
        String username,
        String nickname,
        String role,
        String status,
        LocalDateTime bannedUntil,
        LocalDateTime mutedUntil,
        String punishReason,
        Integer postCount,
        Integer questionCount,
        Integer answerCount,
        LocalDateTime createdAt
) {
}
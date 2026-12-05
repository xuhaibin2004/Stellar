package com.stellarloft.common.api.stats;

import java.util.List;
import java.util.Map;

/**
 * identity 域统计快照（{@code GET /internal/statistics/identity}）。
 *
 * <p>只读、无 PII：不含 email / phone / password_hash，只下发计数。
 * 由治理域运营看板消费，替代其直查 {@code t_user} / {@code t_account_token} / {@code t_account_export}。
 *
 * <p>趋势字段在调用方未传 {@code from} 时为空列表（不是 null），表示「本次不需要趋势」。
 *
 * @param users         用户规模与生效处罚
 * @param lifecycle     账号生命周期（注销 / 导出）
 * @param newUsersTrend 每日新增用户（{@code created_at} 口径，{@code deleted = 0}）
 */
public record IdentityStatsSnapshot(Users users, Lifecycle lifecycle, List<DailyCount> newUsersTrend) {

    /**
     * 用户规模与生效处罚。
     *
     * @param total           未注销用户数（{@code deleted = 0}）
     * @param deleted         已注销用户数（{@code deleted = 1}）
     * @param banned          生效封禁数（{@code status = BANNED} 且 {@code banned_until} 为 NULL 或未到期）
     * @param muted           生效禁言数（{@code muted_until} 未到期）
     * @param twoFactorEnabled 已启用两步验证数
     * @param emailVerified   已验证邮箱数
     */
    public record Users(int total, int deleted, int banned, int muted, int twoFactorEnabled, int emailVerified) {
    }

    /**
     * 账号生命周期。
     *
     * @param pendingDeletions    待确认注销数（{@code DELETE_ACCOUNT} 令牌未消费且未过期）
     * @param exportsTotal        导出任务总数
     * @param exportStatusCounts  导出状态分布原始行（键为库内字面量大写，补零由调用方按枚举常量负责）
     * @param exportsLast7d       近 7 天发起导出数
     */
    public record Lifecycle(int pendingDeletions, int exportsTotal,
                            Map<String, Integer> exportStatusCounts, int exportsLast7d) {
    }
}

package com.stellarloft.common.api.stats;

import java.util.List;
import java.util.Map;

/**
 * mail 域统计快照（{@code GET /internal/statistics/mail}）。
 *
 * <p>只读、无 PII：不含 {@code to_email}（收件地址属 PII），只有计数。
 * 由治理域运营看板消费，替代其直查 {@code t_email_outbox} / {@code t_email_suppression}。
 *
 * <p>两个分布 Map 的键是库内字面量原样（大写），补零由调用方按 {@code MailStatusRef} /
 * {@code MailCategoryRef} 常量负责——契约层不复制枚举，避免两处字面量漂移。
 *
 * @param sentLast7d           近 7 天入队且已 SENT（{@code created_at} 入队口径）
 * @param failedLast7d         近 7 天入队且 FAILED
 * @param skippedLast7d        近 7 天入队且 SKIPPED
 * @param hardBounce           硬退信数（{@code failure_class = 'PERMANENT'}）
 * @param suppression          抑制列表行数
 * @param avgAttemptsSent      SENT 行平均尝试次数（一位小数）；无 SENT 行时为 {@code null}
 * @param outboxStatusCounts   outbox 状态分布原始行
 * @param outboxCategoryCounts outbox 类别分布原始行
 * @param emailsSentTrend      每日发信数（SENT 行按 {@code sent_at} 计；{@code from} 缺省时为空列表）
 */
public record MailStatsSnapshot(int sentLast7d, int failedLast7d, int skippedLast7d,
                                int hardBounce, int suppression, Double avgAttemptsSent,
                                Map<String, Integer> outboxStatusCounts,
                                Map<String, Integer> outboxCategoryCounts,
                                List<DailyCount> emailsSentTrend) {
}

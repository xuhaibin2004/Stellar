package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * 邮件投递快照。计数字段一律 int / Integer（Long 会被全局 Jackson 序列化成字符串，统计必须是 JSON number）。
 *
 * <p>「近 7 天」按 created_at 入队时间（取舍 317）；成功率分母 = sent + failed，skipped 不拉低（取舍 318）。
 */
@Schema(description = "邮件投递快照（仅 ADMIN）")
public record MailStatsResponse(

        @Schema(description = "五态分布（键 = pending/sending/sent/failed/skipped，缺态补 0）")
        Map<String, Integer> byStatus,

        @Schema(description = "近 7 天入队且终态 SENT 的邮件数")
        int sentLast7d,

        @Schema(description = "近 7 天终态 FAILED 的邮件数")
        int failedLast7d,

        @Schema(description = "近 7 天 SKIPPED 的邮件数（被抑制 / 免打扰 / 退订拦截）")
        int skippedLast7d,

        @Schema(description = "投递成功率（近 7 天 sent / (sent + failed) * 100，一位小数；无投递为 null）")
        Double successRate,

        @Schema(description = "硬退信数（failure_class = PERMANENT 全量）")
        int hardBounces,

        @Schema(description = "抑制列表行数（t_email_suppression 全量）")
        int suppressions,

        @Schema(description = "SENT 行平均投递尝试次数（一位小数；无 SENT 行为 null）")
        Double avgAttemptsSent,

        @Schema(description = "发信结构（键 = MailCategory 七枚举名，缺类补 0；脏值不计入）")
        Map<String, Integer> byCategory
) {
}

package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * 账号生命周期快照。计数字段一律 int / Integer（Long 会被全局 Jackson 序列化成字符串，统计必须是 JSON number）。
 *
 * <p>只读聚合账号域既有表（t_user / t_account_token / t_account_export），不含任何 PII 列。
 */
@Schema(description = "账号生命周期快照（仅 ADMIN）")
public record AccountStatsResponse(

        @Schema(description = "有效用户数（deleted = 0）")
        int usersTotal,

        @Schema(description = "已注销用户数（deleted = 1）")
        int usersDeleted,

        @Schema(description = "待确认注销数（DELETE_ACCOUNT 令牌未消费且未过期）")
        int pendingDeletions,

        @Schema(description = "导出任务总数")
        int exportsTotal,

        @Schema(description = "导出四态分布（键 = pending/running/completed/failed，缺态补 0）")
        Map<String, Integer> exportsByStatus,

        @Schema(description = "近 7 天发起的导出数")
        int exportsLast7d,

        @Schema(description = "启用两步验证的用户数（deleted = 0 且 totp_enabled_at 非空）")
        int twoFactorEnabled,

        @Schema(description = "已验证邮箱的用户数（deleted = 0 且 email_verified_at 非空）")
        int emailVerified,

        @Schema(description = "邮箱验证率（emailVerified / usersTotal * 100，一位小数；usersTotal = 0 为 null）")
        Double emailVerifiedRate
) {
}
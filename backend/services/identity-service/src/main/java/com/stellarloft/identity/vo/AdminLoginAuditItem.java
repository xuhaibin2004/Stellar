package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 后台登录审计项（仅 ADMIN）。与用户自助 {@link LoginHistoryItem} 同口径脱敏：
 * IP 只回脱敏值，绝无完整 {@code client_ip}；额外透出 {@code userId}——
 * 撞库探测 / 不存在账号 / 纯 IP 限流样本该值为 null（用户自助查询永远看不到这部分）。
 */
@Schema(description = "后台登录审计项")
public record AdminLoginAuditItem(

        @Schema(description = "日志 ID（字符串形式）")
        Long id,

        @Schema(description = "命中用户 ID；账号不存在 / 纯 IP 探测时为 null", nullable = true)
        Long userId,

        @Schema(description = "脱敏账号", nullable = true)
        String accountMasked,

        @Schema(description = "结果：SUCCESS / FAILED / BLOCKED / CHALLENGE / RATE_LIMITED")
        String result,

        @Schema(description = "结果中文标签")
        String resultLabel,

        @Schema(description = "细分原因（如 BAD_CREDENTIALS / REFRESH_TOKEN_REUSE）", nullable = true)
        String reason,

        @Schema(description = "原因中文标签", nullable = true)
        String reasonLabel,

        @Schema(description = "脱敏 IP（保留前几段，绝无完整 IP）", nullable = true)
        String ipMasked,

        @Schema(description = "设备短标签（如 Chrome · Windows）", nullable = true)
        String deviceLabel,

        @Schema(description = "User-Agent（截断 120 字符）", nullable = true)
        String userAgent,

        @Schema(description = "记录时间")
        LocalDateTime createdAt
) {
}

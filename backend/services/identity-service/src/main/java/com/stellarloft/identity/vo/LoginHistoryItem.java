package com.stellarloft.identity.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 登录历史项（t_login_audit 展示层投影）。
 *
 * <p>隐私红线：绝不返回 {@code clientIp} 明文，只有 {@code ipMasked}（IPv4 前三段 / IPv6 前四组）；
 * {@code accountMasked} 本身已是脱敏值，空串归一为 null。
 */
@Schema(description = "登录历史项")
public record LoginHistoryItem(
        Long id,
        @Schema(description = "SUCCESS / FAILED / BLOCKED / CHALLENGE / RATE_LIMITED") String result,
        @Schema(description = "结果中文标签，如「登录成功」") String resultLabel,
        @Schema(description = "细分原因原始值，如 BAD_CREDENTIALS / TWO_FACTOR_TOTP", nullable = true) String reason,
        @Schema(description = "原因中文标签；未知原因原值透传", nullable = true) String reasonLabel,
        @Schema(description = "脱敏账号（a***@example.com 等）；无账号（如令牌重放）为 null", nullable = true) String accountMasked,
        @Schema(description = "「Chrome · Windows」短标签") String deviceLabel,
        @Schema(description = "User-Agent（≤120 字符）", nullable = true) String userAgent,
        @Schema(description = "脱敏 IP：IPv4 前三段 / IPv6 前四组；unknown 为 null", nullable = true) String ipMasked,
        LocalDateTime createdAt) {
}

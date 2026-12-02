package com.stellarloft.identity.converter;

import com.stellarloft.identity.entity.LoginAudit;
import com.stellarloft.identity.vo.AdminLoginAuditItem;
import com.stellarloft.identity.vo.LoginHistoryItem;

import java.time.LocalDateTime;

/**
 * 登录审计实体的装配入口（{@code ArchitectureGateTest} 要求每个实体都有对应 converter）。
 *
 * <p>脱敏与截断都放在这里，调用方只给原始值——避免各处各写一遍掩码规则。
 */
public final class LoginAuditConverter {

    /** UA 上限与表结构一致 */
    private static final int MAX_USER_AGENT_LENGTH = 255;
    /** IP 上限与表结构一致（45 兼容 IPv6） */
    private static final int MAX_IP_LENGTH = 45;
    /** 历史展示层 UA 截断上限（与 UserTokenConverter 口径一致） */
    private static final int MAX_HISTORY_USER_AGENT_LENGTH = 120;

    private LoginAuditConverter() {
    }

    public static LoginAudit toEntity(Long userId, String accountMasked, String result, String reason,
                                      String clientIp, String userAgent, LocalDateTime now) {
        LoginAudit row = new LoginAudit();
        row.setUserId(userId);
        row.setAccountMasked(truncate(accountMasked, 64));
        row.setResult(result);
        row.setReason(truncate(reason, 32));
        row.setClientIp(truncate(clientIp, MAX_IP_LENGTH));
        row.setUserAgent(truncate(userAgent, MAX_USER_AGENT_LENGTH));
        row.setCreatedAt(now);
        return row;
    }

    /**
     * 组装登录历史展示项。IP 与设备标签由调用方经 {@code IpMask.mask} / {@code DeviceLabels.of}
     * 计算后传入，本方法绝不接触 {@code row.getClientIp()} 原文以外的脱敏逻辑，也绝不回传完整 IP。
     */
    public static LoginHistoryItem toHistoryItem(LoginAudit row, String deviceLabel, String ipMasked) {
        String accountMasked = row.getAccountMasked();
        return new LoginHistoryItem(
                row.getId(),
                row.getResult(),
                resultLabelOf(row.getResult()),
                row.getReason(),
                reasonLabelOf(row.getReason()),
                accountMasked == null || accountMasked.isBlank() ? null : accountMasked,
                deviceLabel,
                truncate(row.getUserAgent(), MAX_HISTORY_USER_AGENT_LENGTH),
                ipMasked,
                row.getCreatedAt());
    }

    /**
     * 组装后台登录审计项（仅 ADMIN）。与 {@link #toHistoryItem} 同口径脱敏：IP 与设备标签由调用方
     * 经 {@code IpMask.mask} / {@code DeviceLabels.of} 计算后传入，绝不回传完整 IP；
     * 额外透出 {@code userId}（撞库探测 / 不存在账号样本为 null，用户自助查询看不到这部分）。
     */
    public static AdminLoginAuditItem toAdminItem(LoginAudit row, String deviceLabel, String ipMasked) {
        String accountMasked = row.getAccountMasked();
        return new AdminLoginAuditItem(
                row.getId(),
                row.getUserId(),
                accountMasked == null || accountMasked.isBlank() ? null : accountMasked,
                row.getResult(),
                resultLabelOf(row.getResult()),
                row.getReason(),
                reasonLabelOf(row.getReason()),
                ipMasked,
                deviceLabel,
                truncate(row.getUserAgent(), MAX_HISTORY_USER_AGENT_LENGTH),
                row.getCreatedAt());
    }

    private static String resultLabelOf(String result) {
        if (result == null) {
            return null;
        }
        return switch (result) {
            case "SUCCESS" -> "登录成功";
            case "FAILED" -> "登录失败";
            case "BLOCKED" -> "登录被拦截";
            case "CHALLENGE" -> "等待两步验证";
            case "RATE_LIMITED" -> "请求过于频繁";
            // 未知结果原值透传，绝不报错
            default -> result;
        };
    }

    private static String reasonLabelOf(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        if (reason.endsWith("_2FA_ENROLL")) {
            return "第三方登录需先启用两步验证";
        }
        if (reason.endsWith("_2FA")) {
            return "第三方登录等待两步验证";
        }
        return switch (reason) {
            case "OAUTH_GITHUB" -> "GitHub 登录";
            case "TWO_FACTOR_TOTP" -> "两步验证（动态口令）";
            case "TWO_FACTOR_RECOVERY_CODE" -> "恢复码验证";
            case "TWO_FACTOR_ENROLL_COMPLETED" -> "两步验证已启用";
            case "TWO_FACTOR_REQUIRED" -> "等待两步验证";
            case "TWO_FACTOR_ENROLL_REQUIRED" -> "需先启用两步验证";
            case "TWO_FACTOR_INVALID" -> "两步验证码错误";
            case "BAD_CREDENTIALS" -> "账号或密码不正确";
            case "REFRESH_TOKEN_REUSE" -> "检测到令牌重放异常";
            case "TOO_MANY_REQUESTS" -> "请求过于频繁";
            case "ACCOUNT_DISABLED", "ACCOUNT_MUTED" -> "账号已封禁或禁用";
            case "OAUTH_STATE_INVALID", "OAUTH_CODE_INVALID", "OAUTH_PROVIDER_ERROR",
                    "OAUTH_EMAIL_MISSING", "OAUTH_EMAIL_CONFLICT" -> "第三方登录异常";
            // 未知原因（含未来新增错误码）原值透传，绝不报错
            default -> reason;
        };
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}

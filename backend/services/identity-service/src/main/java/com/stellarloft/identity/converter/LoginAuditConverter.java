package com.stellarloft.identity.converter;

import com.stellarloft.identity.entity.LoginAudit;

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

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}

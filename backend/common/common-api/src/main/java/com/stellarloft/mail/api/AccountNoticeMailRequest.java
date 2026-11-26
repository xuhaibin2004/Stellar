package com.stellarloft.mail.api;

import java.time.LocalDateTime;

/**
 * 内部接口 I2：发送账号安全状态变更通知邮件请求（D2：{@code newEmail} 仅 {@code EMAIL_CHANGED} 需要）。
 */
public record AccountNoticeMailRequest(
        String noticeType,
        Long userId,
        String toEmail,
        String newEmail,
        LocalDateTime occurredAt,
        String dedupeKey
) {
}
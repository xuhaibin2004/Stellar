package com.stellarloft.mail.api;

import java.time.LocalDateTime;

/**
 * 内部接口 I1：发送带确认链接的账号事务邮件请求。
 */
public record AccountTokenMailRequest(
        String purpose,
        Long userId,
        String toEmail,
        Long tokenId,
        String link,
        LocalDateTime expiresAt,
        String dedupeKey
) {
}
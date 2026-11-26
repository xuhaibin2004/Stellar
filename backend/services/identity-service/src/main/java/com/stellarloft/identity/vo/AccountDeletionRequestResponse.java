package com.stellarloft.identity.vo;

import java.time.LocalDateTime;

/** 接口 185：确认邮件已入队或复用 pending。 */
public record AccountDeletionRequestResponse(
        boolean emailSent,
        String emailMasked,
        LocalDateTime expiresAt,
        String mailStatus,
        String reason,
        boolean canResend) {
}
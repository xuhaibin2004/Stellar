package com.stellarloft.identity.vo;

import java.time.LocalDateTime;

/** 接口 186：无 pending 时两个时间为 null。 */
public record AccountDeletionStatusResponse(
        boolean pending,
        LocalDateTime requestedAt,
        LocalDateTime expiresAt) {
}
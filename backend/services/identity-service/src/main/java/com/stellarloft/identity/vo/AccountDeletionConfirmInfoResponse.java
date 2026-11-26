package com.stellarloft.identity.vo;

import java.time.LocalDateTime;

/** 接口 188：无效 / 过期 / 已用统一 200 + valid=false。 */
public record AccountDeletionConfirmInfoResponse(
        boolean valid,
        String reason,
        String nicknameMasked,
        LocalDateTime expiresAt,
        boolean used) {
}
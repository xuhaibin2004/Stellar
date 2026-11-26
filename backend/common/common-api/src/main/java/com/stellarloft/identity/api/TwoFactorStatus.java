package com.stellarloft.identity.api;

import java.time.LocalDateTime;

/** 2FA 内部状态（账号安全页 140 与 Service 间传递）。 */
public record TwoFactorStatus(boolean enabled, boolean pending,
                              LocalDateTime enabledAt, int recoveryCodesRemaining) {

    public static TwoFactorStatus disabled() {
        return new TwoFactorStatus(false, false, null, 0);
    }
}
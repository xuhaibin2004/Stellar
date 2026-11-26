package com.stellarloft.identity.converter;

import com.stellarloft.identity.entity.UserToken;
import com.stellarloft.identity.vo.AccountSessionItem;

/** 刷新令牌实体 → 登录设备列表项。 */
public final class UserTokenConverter {

    private static final int MAX_USER_AGENT_LENGTH = 120;

    private UserTokenConverter() {
    }

    public static AccountSessionItem toSession(UserToken token,
                                               String deviceLabel,
                                               String maskedIp,
                                               boolean current) {
        return new AccountSessionItem(
                token.getId(),
                deviceLabel,
                truncate(token.getUserAgent(), MAX_USER_AGENT_LENGTH),
                maskedIp,
                token.getCreatedAt(),
                token.getLastUsedAt(),
                token.getExpiresAt(),
                current);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}

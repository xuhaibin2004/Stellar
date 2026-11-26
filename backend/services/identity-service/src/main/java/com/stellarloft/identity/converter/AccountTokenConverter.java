package com.stellarloft.identity.converter;

import com.stellarloft.identity.domain.service.AccountTokenPurpose;
import com.stellarloft.identity.entity.AccountToken;
import com.stellarloft.identity.vo.EmailConfirmInfoResponse;

/** 账号安全令牌 → 邮箱确认信息响应。 */
public final class AccountTokenConverter {

    private AccountTokenConverter() {
    }

    public static EmailConfirmInfoResponse toConfirmInfo(AccountToken token,
                                                         AccountTokenPurpose purpose,
                                                         String maskedEmail) {
        return new EmailConfirmInfoResponse(
                true,
                null,
                purpose.name(),
                maskedEmail,
                token.getExpiresAt());
    }

    public static EmailConfirmInfoResponse invalid(String reason) {
        return new EmailConfirmInfoResponse(false, reason, null, null, null);
    }
}

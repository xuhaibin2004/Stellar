package com.stellarloft.mail.converter;

import com.stellarloft.mail.domain.service.MailCategory;
import com.stellarloft.mail.vo.EmailUnsubscribeInfoResponse;
import com.stellarloft.mail.vo.EmailUnsubscribeResponse;

/**
 * 退订 token / 结果 → VO 的转换。
 */
public final class EmailUnsubscribeConverter {

    private static final String REASON_INVALID = "INVALID";
    private static final String REASON_EXPIRED = "EXPIRED";
    private static final String REASON_USED = "USED";

    private EmailUnsubscribeConverter() {
    }

    public static EmailUnsubscribeInfoResponse toInfo(String category, MailCategory parsedCategory,
                                                      String emailMasked, boolean used, boolean expired) {
        return new EmailUnsubscribeInfoResponse(
                !used && !expired,
                category,
                parsedCategory == null ? null : parsedCategory.label(),
                emailMasked,
                used);
    }

    public static EmailUnsubscribeInfoResponse invalidInfo() {
        return new EmailUnsubscribeInfoResponse(false, null, null, null, false);
    }

    public static EmailUnsubscribeResponse success(String category, String scope) {
        return new EmailUnsubscribeResponse(true, category, scope, null);
    }

    public static EmailUnsubscribeResponse invalid() {
        return new EmailUnsubscribeResponse(false, null, null, REASON_INVALID);
    }

    public static EmailUnsubscribeResponse used(String category) {
        return new EmailUnsubscribeResponse(false, category, null, REASON_USED);
    }

    public static EmailUnsubscribeResponse usedWithScope(String category, String scope) {
        return new EmailUnsubscribeResponse(false, category, scope, REASON_USED);
    }

    public static EmailUnsubscribeResponse expired(String category) {
        return new EmailUnsubscribeResponse(false, category, null, REASON_EXPIRED);
    }
}

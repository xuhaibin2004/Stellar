package com.stellarloft.mail.converter;

import com.stellarloft.mail.domain.service.MailQuietHours;
import com.stellarloft.mail.dto.UpdateEmailPreferenceRequest;
import com.stellarloft.mail.entity.EmailPreference;
import com.stellarloft.mail.vo.EmailPreferenceResponse;

import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * EmailPreference 的 Entity ↔ DTO ↔ VO 转换。
 *
 * <p>无行语义集中在此：总开关关闭、五类默认开启、免打扰默认关闭。
 */
public final class EmailPreferenceConverter {

    private EmailPreferenceConverter() {
    }

    public static EmailPreferenceResponse toVo(EmailPreference row, String email,
                                               boolean emailAvailable, LocalDateTime lastSentAt) {
        if (row == null) {
            return new EmailPreferenceResponse(false, email, emailAvailable,
                    true, true, true, true, true,
                    false, MailQuietHours.DEFAULT_START, MailQuietHours.DEFAULT_END,
                    lastSentAt);
        }
        return new EmailPreferenceResponse(
                enabled(row), email, emailAvailable,
                flag(row.getCommentEnabled()), flag(row.getMentionEnabled()),
                flag(row.getQaEnabled()), flag(row.getFollowEnabled()),
                flag(row.getDigestEnabled()),
                on(row.getQuietEnabled()),
                quietStart(row.getQuietStart()), quietEnd(row.getQuietEnd()),
                lastSentAt);
    }

    /** DTO → Entity：九个字段全量覆盖 */
    public static void apply(EmailPreference row, UpdateEmailPreferenceRequest request) {
        row.setEnabled(bit(request.enabled()));
        row.setCommentEnabled(bit(request.commentEnabled()));
        row.setMentionEnabled(bit(request.mentionEnabled()));
        row.setQaEnabled(bit(request.qaEnabled()));
        row.setFollowEnabled(bit(request.followEnabled()));
        row.setDigestEnabled(bit(request.digestEnabled()));
        row.setQuietEnabled(bit(request.quietEnabled()));
        row.setQuietStart(request.quietStart());
        row.setQuietEnd(request.quietEnd());
    }

    public static int bit(Boolean value) {
        return Boolean.TRUE.equals(value) ? 1 : 0;
    }

    public static boolean enabled(EmailPreference row) {
        return row.getEnabled() != null && row.getEnabled() == 1;
    }

    public static boolean flag(Integer value) {
        return value == null || value == 1;
    }

    /** 免打扰开关与类别开关语义相反：null 视为关闭 */
    public static boolean on(Integer value) {
        return value != null && value == 1;
    }

    public static LocalTime quietStart(LocalTime value) {
        return value == null ? MailQuietHours.DEFAULT_START : value;
    }

    public static LocalTime quietEnd(LocalTime value) {
        return value == null ? MailQuietHours.DEFAULT_END : value;
    }
}

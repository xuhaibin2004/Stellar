package com.stellarloft.notification.converter;

import com.stellarloft.notification.entity.NotificationPreference;
import com.stellarloft.notification.vo.NotificationPreferenceResponse;

/** NotificationPreference 的 Entity ↔ VO 转换。 */
public final class NotificationPreferenceConverter {

    private NotificationPreferenceConverter() {
    }

    public static NotificationPreferenceResponse allEnabled() {
        return new NotificationPreferenceResponse(true, true, true, true, true, true);
    }

    public static NotificationPreferenceResponse toResponse(NotificationPreference row) {
        return new NotificationPreferenceResponse(
                enabled(row.getMentionEnabled()),
                enabled(row.getCommentEnabled()),
                enabled(row.getInteractionEnabled()),
                enabled(row.getFollowEnabled()),
                enabled(row.getQaEnabled()),
                enabled(row.getBadgeEnabled()));
    }

    /** NULL 视为开启（列有 DEFAULT 1，防御式处理）。 */
    public static int toFlag(Boolean value) {
        return Boolean.TRUE.equals(value) ? 1 : 0;
    }

    private static boolean enabled(Integer value) {
        return value == null || value == 1;
    }
}

package com.stellarloft.notification.converter;

import com.stellarloft.notification.domain.service.DigestFrequency;
import com.stellarloft.notification.domain.service.DigestGroupKey;
import com.stellarloft.notification.entity.NotificationDigest;
import com.stellarloft.notification.map.NotificationEmailMapper;
import com.stellarloft.notification.entity.NotificationDigestItem;
import com.stellarloft.notification.entity.NotificationDigestSetting;
import com.stellarloft.notification.vo.NotificationDigestDetailResponse;
import com.stellarloft.notification.vo.NotificationDigestItemResponse;
import com.stellarloft.notification.vo.NotificationDigestSettingResponse;
import com.stellarloft.notification.vo.NotificationDigestSummaryResponse;

import java.util.List;

/** 摘要实体 ↔ VO 转换。 */
public final class NotificationDigestConverter {

    public static final int DEFAULT_HOUR = 9;
    public static final int DEFAULT_DAY_OF_WEEK = 1;

    private NotificationDigestConverter() {
    }

    public static NotificationDigestSettingResponse defaults() {
        return new NotificationDigestSettingResponse(false, DigestFrequency.DAILY.name(),
                DEFAULT_HOUR, DEFAULT_DAY_OF_WEEK, null);
    }

    public static NotificationDigestSettingResponse toSettingResponse(NotificationDigestSetting row) {
        return new NotificationDigestSettingResponse(
                row.getEnabled() != null && row.getEnabled() == 1,
                DigestFrequency.parse(row.getFrequency()).name(),
                row.getDeliveryHour() == null ? DEFAULT_HOUR : row.getDeliveryHour(),
                row.getDeliveryDayOfWeek() == null ? DEFAULT_DAY_OF_WEEK : row.getDeliveryDayOfWeek(),
                row.getLastGeneratedAt());
    }

    public static NotificationDigestSummaryResponse toSummary(NotificationDigest digest) {
        return new NotificationDigestSummaryResponse(
                digest.getId(), DigestFrequency.parse(digest.getFrequency()).name(),
                digest.getPeriodStart(), digest.getPeriodEnd(),
                digest.getNotificationCount(), digest.getActorCount(), digest.getGroupCount(),
                digest.getCreatedAt());
    }

    public static NotificationDigestDetailResponse toDetail(NotificationDigest digest,
                                                            List<NotificationDigestItemResponse> items) {
        return new NotificationDigestDetailResponse(
                digest.getId(), DigestFrequency.parse(digest.getFrequency()).name(),
                digest.getPeriodStart(), digest.getPeriodEnd(),
                digest.getNotificationCount(), digest.getActorCount(), digest.getGroupCount(),
                digest.getCreatedAt(), items);
    }

    public static NotificationDigestItemResponse toItem(NotificationDigestItem item) {
        DigestGroupKey key = DigestGroupKey.parse(item.getGroupKey());
        return new NotificationDigestItemResponse(
                key.name(), key.label(), item.getItemCount(), item.getSampleContent(), item.getActorId(),
                item.getPostId(), item.getCommentId(), item.getQuestionId(), item.getAnswerId(),
                item.getAnswerCommentId(), item.getQuestionCommentId(), item.getLatestAt(),
                NotificationEmailMapper.linkPathOf(item));
    }
}

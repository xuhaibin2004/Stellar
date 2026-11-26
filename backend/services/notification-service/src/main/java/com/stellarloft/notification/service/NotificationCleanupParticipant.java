package com.stellarloft.notification.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.notification.entity.NotificationDigest;
import com.stellarloft.notification.entity.NotificationDigestSetting;
import com.stellarloft.notification.map.NotificationDigestItemMapper;
import com.stellarloft.notification.map.NotificationDigestMapper;
import com.stellarloft.notification.map.NotificationDigestSettingMapper;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.map.NotificationMapper;
import com.stellarloft.notification.entity.NotificationPreference;
import com.stellarloft.notification.map.NotificationPreferenceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 注销参与者（order=70）：删除通知、偏好、摘要设置、摘要项与摘要头五张表数据。
 */
@Component
@RequiredArgsConstructor
public class NotificationCleanupParticipant implements UserDeletionParticipant {

    private final NotificationMapper notificationMapper;
    private final NotificationPreferenceMapper notificationPreferenceMapper;
    private final NotificationDigestMapper notificationDigestMapper;
    private final NotificationDigestItemMapper notificationDigestItemMapper;
    private final NotificationDigestSettingMapper notificationDigestSettingMapper;

    @Override
    public int order() {
        return 70;
    }

    @Override
    public String name() {
        return "notification-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        notificationMapper.delete(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getRecipientId, userId)
                .or()
                .eq(Notification::getActorId, userId));
        notificationPreferenceMapper.delete(new LambdaQueryWrapper<NotificationPreference>()
                .eq(NotificationPreference::getUserId, userId));
        notificationDigestSettingMapper.delete(new LambdaQueryWrapper<NotificationDigestSetting>()
                .eq(NotificationDigestSetting::getUserId, userId));
        List<NotificationDigest> digests = notificationDigestMapper.selectList(
                new LambdaQueryWrapper<NotificationDigest>()
                        .eq(NotificationDigest::getUserId, userId));
        if (!digests.isEmpty()) {
            List<Long> ids = digests.stream().map(NotificationDigest::getId).toList();
            notificationDigestItemMapper.deleteByDigestIds(ids);
            notificationDigestMapper.deleteByIds(ids);
        }
    }
}

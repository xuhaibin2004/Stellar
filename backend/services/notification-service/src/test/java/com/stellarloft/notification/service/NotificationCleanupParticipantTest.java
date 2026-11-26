package com.stellarloft.notification.service;

import com.stellarloft.notification.entity.NotificationDigest;
import com.stellarloft.notification.map.NotificationDigestItemMapper;
import com.stellarloft.notification.map.NotificationDigestMapper;
import com.stellarloft.notification.map.NotificationDigestSettingMapper;
import com.stellarloft.notification.map.NotificationMapper;
import com.stellarloft.notification.map.NotificationPreferenceMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationCleanupParticipantTest {

    private final NotificationMapper notificationMapper = mock(NotificationMapper.class);
    private final NotificationPreferenceMapper preferenceMapper = mock(NotificationPreferenceMapper.class);
    private final NotificationDigestMapper digestMapper = mock(NotificationDigestMapper.class);
    private final NotificationDigestItemMapper digestItemMapper = mock(NotificationDigestItemMapper.class);
    private final NotificationDigestSettingMapper digestSettingMapper = mock(NotificationDigestSettingMapper.class);
    private final NotificationCleanupParticipant participant = new NotificationCleanupParticipant(
            notificationMapper, preferenceMapper, digestMapper, digestItemMapper, digestSettingMapper);

    @Test
    void deletesDigestItemsByDigestIdNotByPrimaryKey() {
        NotificationDigest first = new NotificationDigest();
        first.setId(11L);
        NotificationDigest second = new NotificationDigest();
        second.setId(22L);
        when(digestMapper.selectList(any())).thenReturn(List.of(first, second));

        participant.deleteUserData(7L);

        verify(digestItemMapper).deleteByDigestIds(List.of(11L, 22L));
        verify(digestMapper).deleteByIds(List.of(11L, 22L));
    }
}

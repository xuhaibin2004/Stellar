package com.stellarloft.notification.outbox;

import com.stellarloft.common.outbox.OutboxRetentionCleaner;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class NotificationOutboxCleanupJobTest {

    private final OutboxRetentionCleaner cleaner = mock(OutboxRetentionCleaner.class);

    @Test
    void cleansNotificationInboxOnly() {
        new NotificationOutboxCleanupJob(cleaner).cleanup();

        verify(cleaner).cleanupInbox(org.mockito.ArgumentMatchers.eq("notification"), any());
        // notification 不生产 Outbox 事件，不该去删别人的 outbox 行
        verify(cleaner, never()).cleanupOutbox(anyString(), any());
    }

    @Test
    void passesCurrentTimeAsRetentionBase() {
        LocalDateTime before = LocalDateTime.now().minusSeconds(1);

        new NotificationOutboxCleanupJob(cleaner).cleanup();

        ArgumentCaptor<LocalDateTime> now = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(cleaner).cleanupInbox(org.mockito.ArgumentMatchers.eq("notification"), now.capture());
        assertThat(now.getValue()).isAfter(before);
    }
}

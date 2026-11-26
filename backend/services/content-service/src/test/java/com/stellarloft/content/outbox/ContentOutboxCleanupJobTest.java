package com.stellarloft.content.outbox;

import com.stellarloft.common.outbox.OutboxRetentionCleaner;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ContentOutboxCleanupJobTest {

    private final OutboxRetentionCleaner cleaner = mock(OutboxRetentionCleaner.class);

    @Test
    void cleansContentOutboxAndInboxWithTheSameTimeBase() {
        new ContentOutboxCleanupJob(cleaner).cleanup();

        verify(cleaner).cleanupOutbox(eq("content"), any());
        verify(cleaner).cleanupInbox(eq("content"), any());
    }
}

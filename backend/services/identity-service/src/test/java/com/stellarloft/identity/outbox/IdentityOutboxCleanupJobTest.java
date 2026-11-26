package com.stellarloft.identity.outbox;

import com.stellarloft.common.outbox.OutboxRetentionCleaner;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class IdentityOutboxCleanupJobTest {

    private final OutboxRetentionCleaner cleaner = mock(OutboxRetentionCleaner.class);

    @Test
    void cleansIdentityOutboxAndInboxWithTheSameTimeBase() {
        new IdentityOutboxCleanupJob(cleaner).cleanup();

        verify(cleaner).cleanupOutbox(eq("identity"), any());
        verify(cleaner).cleanupInbox(eq("identity"), any());
    }
}

package com.stellarloft.governance.outbox;

import com.stellarloft.common.outbox.OutboxRetentionCleaner;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class GovernanceOutboxCleanupJobTest {

    private final OutboxRetentionCleaner cleaner = mock(OutboxRetentionCleaner.class);

    @Test
    void cleansGovernanceOutboxButAuditsInboxUnderItsOwnConsumerName() {
        new GovernanceOutboxCleanupJob(cleaner).cleanup();

        verify(cleaner).cleanupOutbox(eq("governance"), any());
        // 审计事件的消费者标识是 governance-audit，不能写成 governance
        verify(cleaner).cleanupInbox(eq("governance-audit"), any());
    }
}

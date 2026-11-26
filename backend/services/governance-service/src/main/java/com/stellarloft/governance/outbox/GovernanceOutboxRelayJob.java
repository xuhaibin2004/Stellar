package com.stellarloft.governance.outbox;

import com.stellarloft.common.outbox.OutboxDispatcher;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * governance 生产 Outbox 投递任务。
 */
@Component
@RequiredArgsConstructor
public class GovernanceOutboxRelayJob {

    private final OutboxDispatcher outboxDispatcher;
    private final GovernanceOutboxHandler handler;

    @Scheduled(fixedDelayString = "${stellar.outbox.dispatch-interval-ms:2000}")
    public void relay() {
        outboxDispatcher.dispatchBatch("governance", handler);
    }
}

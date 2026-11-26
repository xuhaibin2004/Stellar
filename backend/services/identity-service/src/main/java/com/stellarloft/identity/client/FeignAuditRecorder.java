package com.stellarloft.identity.client;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.moderation.api.AuditRecordRequest;
import com.stellarloft.moderation.api.AuditRecorder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 治理审计的 Outbox 实现（identity 侧）。
 */
@Component
@RequiredArgsConstructor
public class FeignAuditRecorder implements AuditRecorder {

    private final OutboxWriter outboxWriter;

    @Override
    public void record(Long operatorId, String action, String targetType, Long targetId, String detail) {
        AuditRecordRequest request = new AuditRecordRequest(operatorId, action, targetType, targetId, detail);
        outboxWriter.append("identity", "MODERATION_AUDIT", "AUDIT",
                "audit:" + targetType + ":" + targetId, request);
    }
}

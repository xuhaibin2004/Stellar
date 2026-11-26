package com.stellarloft.content.client;

import com.stellarloft.common.outbox.OutboxWriter;
import com.stellarloft.moderation.api.AuditRecordRequest;
import com.stellarloft.moderation.api.AuditRecorder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 治理审计的 Outbox 实现（content 侧）。
 *
 * <p>审计行与业务写同事务落入 Outbox，由 relay 投递到 governance；不再在事务内执行 Feign，
 * 下游不可用时也不会回滚已完成的板块/标签变更。
 */
@Component
@RequiredArgsConstructor
public class FeignAuditRecorder implements AuditRecorder {

    private final OutboxWriter outboxWriter;

    @Override
    public void record(Long operatorId, String action, String targetType, Long targetId, String detail) {
        AuditRecordRequest request = new AuditRecordRequest(operatorId, action, targetType, targetId, detail);
        outboxWriter.append("content", "MODERATION_AUDIT", "AUDIT",
                "audit:" + targetType + ":" + targetId, request);
    }
}

package com.stellarloft.identity.outbox;

import com.stellarloft.common.outbox.OutboxWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AccountNoticeOutbox {

    private final OutboxWriter outboxWriter;

    public String append(Long userId, String noticeType, LocalDateTime occurredAt) {
        String eventId = UUID.randomUUID().toString();
        AccountNoticeEvent payload = new AccountNoticeEvent(userId, noticeType, occurredAt, eventId);
        return outboxWriter.append("identity", "ACCOUNT_NOTICE", noticeType,
                "user:" + userId, payload, eventId);
    }

    public record AccountNoticeEvent(Long userId, String noticeType,
                                     LocalDateTime occurredAt, String dedupeKey) {
    }
}

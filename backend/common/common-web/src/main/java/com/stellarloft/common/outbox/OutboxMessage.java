package com.stellarloft.common.outbox;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * t_event_outbox 行。
 */
@Getter
@Setter
public class OutboxMessage {

    private Long id;
    private String eventId;
    private String producer;
    private String topic;
    private String eventType;
    private String aggregateKey;
    private String payload;
    private String status;
    private int attempts;
    private LocalDateTime nextRetryAt;
    private String claimId;
    private String lastError;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime sentAt;
}

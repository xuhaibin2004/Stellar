package com.stellarloft.mail.api;

public record MailEnqueueResult(String status, String reason, Long outboxId) {

    public static MailEnqueueResult queued(Long outboxId) {
        return new MailEnqueueResult("QUEUED", null, outboxId);
    }

    public static MailEnqueueResult skipped(String reason) {
        return new MailEnqueueResult("SKIPPED", reason, null);
    }
}

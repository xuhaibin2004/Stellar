package com.stellarloft.mail.api;

/**
 * outbox 状态常量镜像（与 {@code t_email_outbox.status} 枚举值保持逐字一致）。
 */
public final class MailStatusRef {

    public static final String PENDING = "PENDING";
    public static final String SENDING = "SENDING";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";
    public static final String SKIPPED = "SKIPPED";

    private MailStatusRef() {
    }
}
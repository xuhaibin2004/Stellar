package com.stellarloft.mail.domain.service;

/**
 * outbox 状态常量。
 *
 * <p>Java 侧只能引用这些常量，禁止在 Service / Mapper 接口里写裸字符串；
 * 例外是 {@code @Update} / {@code @Delete} 里的 SQL 文本（SQL 无法引用 Java 常量），
 * 那些字面量必须与这里逐字一致。
 */
public final class MailStatus {

    public static final String PENDING = "PENDING";
    public static final String SENDING = "SENDING";
    public static final String DELIVERY_UNKNOWN = "DELIVERY_UNKNOWN";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";
    public static final String SKIPPED = "SKIPPED";

    private MailStatus() {
    }
}
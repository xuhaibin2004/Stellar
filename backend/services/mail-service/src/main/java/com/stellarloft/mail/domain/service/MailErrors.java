package com.stellarloft.mail.domain.service;

/**
 * 失败原因脱敏：去掉收件邮箱、截断到 200 code point。
 *
 * <p>SMTP 的异常 message 常带收件人地址（如 "550 5.1.1 user@x.com: Recipient address rejected"），
 * 直接落 last_error 或打日志就是把 PII 写进库 / 日志。这里统一替换成 ***，
 * 并按 code point 截断，避免切碎 emoji。
 */
public final class MailErrors {

    /** 与 t_email_outbox.last_error 的 VARCHAR(200) 对齐 */
    private static final int MAX_CODE_POINTS = 200;

    public static String sanitize(Throwable error, String toEmail) {
        String message = error == null
                ? "unknown"
                : error.getClass().getSimpleName()
                + (error.getMessage() == null ? "" : ": " + error.getMessage());
        if (toEmail != null && !toEmail.isBlank()) {
            message = message.replace(toEmail, "***");
        }
        int[] points = message.codePoints().toArray();
        if (points.length <= MAX_CODE_POINTS) {
            return message;
        }
        return new String(points, 0, MAX_CODE_POINTS - 1) + "…";
    }

    private MailErrors() {
    }
}
package com.stellarloft.mail.domain.service;

import java.util.Map;

/**
 * 传输层入参：与 outbox 行解耦，FILE / SMTP 共用。
 *
 * <p>headers 用于 List-Unsubscribe 这类附加头；不可变副本，避免调用方后续修改。
 */
public record MailMessage(String from, String to, String subject, String text, String html,
                          Map<String, String> headers) {

    public MailMessage {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }
}
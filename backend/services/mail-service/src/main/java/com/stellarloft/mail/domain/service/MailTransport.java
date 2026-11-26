package com.stellarloft.mail.domain.service;

/**
 * 邮件传输：FILE（本地 .eml）/ SMTP（真实投递）二选一。
 *
 * <p>实现由 {@code stellar.mail.transport} 条件装配，容器里恰好一个 Bean；
 * 调度器只依赖本接口，不关心具体传输。
 */
public interface MailTransport {

    void send(MailMessage message);
}
package com.stellarloft.mail.client;

/**
 * identity 用户目录不可用（网络 / 超时 / 5xx / 空响应）。
 *
 * <p>标记为<b>可重试</b>：{@code EmailDispatcher} 捕获后不会把邮件标成 SKIPPED，
 * 而是按 {@code MailBackoff} 退避重试；{@code AccountMailServiceImpl} 则直接向上抛出，
 * 让调用方感知「邮件没入队」，避免安全通知静默丢失。
 */
public class MailUserDirectoryUnavailableException extends RuntimeException {

    public MailUserDirectoryUnavailableException(Long userId, Throwable cause) {
        super("identity 用户目录不可用: userId=" + userId, cause);
    }
}

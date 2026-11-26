package com.stellarloft.mail.gateway.impl;

import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.domain.service.MailMessage;
import com.stellarloft.mail.domain.service.MailTransport;
import com.stellarloft.mail.domain.service.MailTransportException;
import jakarta.annotation.PreDestroy;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.SendFailedException;
import jakarta.mail.Transport;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;

/**
 * SMTP 传输：每个 worker 独占一个 Transport，连接池有界且失败即销毁。
 * JavaMailSender 仅用于读取服务端配置，实际发送不走共享 Transport。
 */
@Slf4j
public class SmtpMailTransport implements MailTransport, AutoCloseable {

    private final Session session;
    private final String host;
    private final int port;
    private final String username;
    private final String password;
    private final MailProperties properties;
    private final SmtpConnectionPool pool;

    public SmtpMailTransport(JavaMailSenderImpl sender, MailProperties properties) {
        this.properties = properties;
        this.host = sender.getHost();
        this.port = sender.getPort();
        this.username = sender.getUsername();
        this.password = sender.getPassword();
        Properties mailProperties = new Properties();
        mailProperties.putAll(sender.getSession().getProperties());
        mailProperties.setProperty("mail.smtp.starttls.enable", "true");
        mailProperties.setProperty("mail.smtp.starttls.required", "true");
        mailProperties.setProperty("mail.smtp.connectiontimeout",
                Long.toString(properties.getSmtp().getConnectionTimeoutMs()));
        mailProperties.setProperty("mail.smtp.timeout",
                Long.toString(properties.getSmtp().getReadTimeoutMs()));
        mailProperties.setProperty("mail.smtp.writetimeout",
                Long.toString(properties.getSmtp().getWriteTimeoutMs()));
        this.session = Session.getInstance(mailProperties);
        this.pool = new SmtpConnectionPool(properties.getSmtp().getPoolSize(),
                Duration.ofMillis(properties.getSmtp().getCheckoutTimeoutMs()),
                Duration.ofMillis(properties.getSmtp().getMaxConnectionAgeMs()),
                this::newTransport, System::nanoTime);
    }

    private Transport newTransport() throws MessagingException {
        Transport transport = session.getTransport("smtp");
        try {
            if (StringUtils.hasText(username)) {
                transport.connect(host, port, username, password);
            } else {
                transport.connect(host, port, null, null);
            }
            return transport;
        } catch (MessagingException | RuntimeException e) {
            try {
                transport.close();
            } catch (MessagingException ignored) {
                // 连接失败即丢弃。
            }
            throw e;
        }
    }

    @Override
    public void send(MailMessage message) {
        MimeMessage mime = buildMessage(message);
        try (SmtpConnectionPool.Lease lease = pool.checkout()) {
            Transport transport = lease.transport();
            try {
                transport.sendMessage(mime, mime.getAllRecipients());
            } catch (MessagingException | RuntimeException e) {
                lease.destroy();
                if (hasValidUnsentAddress(e)) {
                    throw MailTransportException.notAccepted("SMTP 明确未接受收件人", e);
                }
                throw new MailTransportException("SMTP 发送失败", e);
            }
        } catch (MailTransportException e) {
            throw e;
        } catch (MessagingException e) {
            throw MailTransportException.notAccepted("SMTP 连接不可用", e);
        }
    }

    MimeMessage buildMessage(MailMessage message) {
        try {
            MimeMessage mime = new MimeMessage(session);
            MimeMessageHelper helper = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
            helper.setFrom(StringUtils.hasText(message.from()) ? message.from() : properties.getFrom());
            helper.setTo(message.to());
            helper.setSubject(message.subject());
            if (message.html() == null) {
                helper.setText(message.text(), false);
            } else {
                helper.setText(message.text(), message.html());
            }
            for (Map.Entry<String, String> header : message.headers().entrySet()) {
                mime.setHeader(header.getKey(), header.getValue());
            }
            return mime;
        } catch (MessagingException e) {
            throw MailTransportException.notAccepted("SMTP 邮件构建失败", e);
        }
    }

    private static boolean hasValidUnsentAddress(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof SendFailedException failed
                    && failed.getValidUnsentAddresses() != null
                    && failed.getValidUnsentAddresses().length > 0) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    @Override
    @PreDestroy
    public void close() {
        pool.close();
    }
}

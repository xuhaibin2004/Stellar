package com.stellarloft.mail.gateway.impl;

import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.domain.service.MailMessage;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SmtpMailTransportTest {

    @Test
    void messageFromWinsAndBlankFromFallsBackToProperties() throws MessagingException {
        MailProperties properties = new MailProperties();
        properties.setFrom("fallback@example.com");
        try (SmtpMailTransport transport = new SmtpMailTransport(sender(), properties)) {
            MimeMessage explicit = transport.buildMessage(message("sender@example.com"));
            MimeMessage fallback = transport.buildMessage(message(" "));

            assertThat(explicit.getFrom()).hasSize(1);
            assertThat(explicit.getFrom()[0].toString()).isEqualTo("sender@example.com");
            assertThat(fallback.getFrom()[0].toString()).isEqualTo("fallback@example.com");
        }
    }

    private static MailMessage message(String from) {
        return new MailMessage(from, "to@example.com", "subject", "text", null, Map.of("X-Test", "yes"));
    }

    private static JavaMailSenderImpl sender() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost("localhost");
        sender.setPort(2525);
        return sender;
    }
}

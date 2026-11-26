package com.stellarloft.mail.gateway.impl;

import com.stellarloft.mail.config.MailProperties;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import com.stellarloft.mail.domain.service.MailMessage;
import com.stellarloft.mail.domain.service.MailTransport;
import com.stellarloft.mail.domain.service.MailTransportException;

/**
 * FILE 传输：把完整 MIME 写成 .eml，用于本地 / 测试 / GUI 全链路验收。
 *
 * <p>不连网：{@code Session.getInstance(new Properties())} 只是构建 MIME 的容器。
 * 文件名只用时间戳 + UUID，**不含收件邮箱**（邮箱在文件内容里，不在文件名 / 日志里扩散）。
 *
 * <p>写入策略：先写同目录临时文件再 move —— 直接写目标文件时崩溃会留下半个 .eml，
 * 而验收脚本可能正好读到它。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "stellar.mail.transport", havingValue = "FILE", matchIfMissing = true)
public class FileMailTransport implements MailTransport {

    private final MailProperties properties;

    @Override
    public void send(MailMessage message) {
        try {
            Session session = Session.getInstance(new Properties());
            MimeMessage mime = new MimeMessage(session);
            MimeMessageHelper helper = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
            helper.setFrom(message.from());
            helper.setTo(message.to());
            helper.setSubject(message.subject());
            if (message.html() == null) {
                helper.setText(message.text(), false);
            } else {
                helper.setText(message.text(), message.html());
            }
            // MimeMessageHelper 没有 addHeader；附加头直接写在 MimeMessage 上
            for (Map.Entry<String, String> header : message.headers().entrySet()) {
                mime.setHeader(header.getKey(), header.getValue());
            }

            Path dir = Paths.get(properties.getOutboxDir());
            Files.createDirectories(dir);
            Path tmp = Files.createTempFile(dir, "mail-", ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) {
                mime.writeTo(out);
            }
            Path target = dir.resolve("mail-" + System.currentTimeMillis() + "-" + UUID.randomUUID() + ".eml");
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            log.info("邮件写入本地 outbox: file={}", target.getFileName());
        } catch (Exception e) {
            throw MailTransportException.notAccepted("写入本地邮件失败", e);
        }
    }
}

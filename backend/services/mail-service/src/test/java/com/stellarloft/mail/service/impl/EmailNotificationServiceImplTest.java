package com.stellarloft.mail.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.domain.service.MailCategory;
import com.stellarloft.mail.dto.DigestMailGroup;
import com.stellarloft.mail.dto.DigestMailTrigger;
import com.stellarloft.mail.dto.MailTrigger;
import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.entity.EmailUnsubscribeToken;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.client.IdentityMailUserClient;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.EmailPreferenceService;
import com.stellarloft.mail.service.EmailSuppressionService;
import com.stellarloft.mail.service.EmailUnsubscribeService;
import com.stellarloft.mail.support.MailRateLimiter;
import com.stellarloft.mail.support.TestTransactionTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailNotificationServiceImplTest {

    private EmailPreferenceService preferenceService;
    private EmailUnsubscribeService unsubscribeService;
    private EmailOutboxMapper outboxMapper;
    private IdentityMailUserClient userDirectoryMapper;
    private EmailSuppressionService suppressionService;
    private MailRateLimiter mailRateLimiter;
    private EmailNotificationServiceImpl service;

    @BeforeEach
    void setUp() {
        preferenceService = mock(EmailPreferenceService.class);
        unsubscribeService = mock(EmailUnsubscribeService.class);
        outboxMapper = mock(EmailOutboxMapper.class);
        userDirectoryMapper = mock(IdentityMailUserClient.class);
        suppressionService = mock(EmailSuppressionService.class);
        mailRateLimiter = mock(MailRateLimiter.class);

        MailProperties properties = new MailProperties();
        Clock clock = Clock.fixed(Instant.parse("2026-11-26T04:00:00Z"), ZoneId.of("Asia/Shanghai"));
        properties.setBaseUrl("http://localhost:5173");
        properties.setApiBaseUrl("http://localhost:8080");
        service = new EmailNotificationServiceImpl(preferenceService, unsubscribeService, outboxMapper,
                userDirectoryMapper, properties, suppressionService, mailRateLimiter, clock,
                TestTransactionTemplate.create());

        MailUserView user = new MailUserView();
        user.setUsername("u7");
        user.setEmail("u7@example.com");
        user.setNickname("U7");
        when(userDirectoryMapper.findById(7L)).thenReturn(Optional.of(user));
        when(preferenceService.isEnabled(eq(7L), any())).thenReturn(true);
        when(preferenceService.quietEndFor(eq(7L), any())).thenReturn(Optional.empty());
        when(suppressionService.isSuppressed(anyString())).thenReturn(false);
    }

    @Test
    void securityMailBypassesHourlyLimiter() {
        service.enqueue(new MailTrigger(7L, MailCategory.SECURITY, 1L, "security", "/settings"));

        verify(mailRateLimiter, never()).tryAcquire(anyLong(), anyString(), anyInt(), any());
        verify(outboxMapper).insert(any(EmailOutbox.class));
    }

    @Test
    void nonSecurityMailOverLimitIsSilentlySkipped() {
        when(mailRateLimiter.tryAcquire(eq(7L), eq("hourly"), anyInt(), eq(Duration.ofHours(1))))
                .thenReturn(false);

        service.enqueue(new MailTrigger(7L, MailCategory.COMMENT, 1L, "comment", "/posts/1"));

        verify(outboxMapper, never()).insert(any(EmailOutbox.class));
    }

    @Test
    void testMailUsesAtomicDoubleBucket() {
        when(mailRateLimiter.tryAcquireAll(eq(7L), any())).thenReturn(false);

        assertThatThrownBy(() -> service.enqueueTest(7L))
                .isInstanceOf(BizException.class)
                .satisfies(e -> org.assertj.core.api.Assertions.assertThat(
                        ((BizException) e).getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
        verify(outboxMapper, never()).insert(any(EmailOutbox.class));
    }

    @Test
    void testMailEnqueuesWhenBothBucketsAvailable() {
        when(mailRateLimiter.tryAcquireAll(eq(7L), any())).thenReturn(true);

        service.enqueueTest(7L);

        verify(mailRateLimiter).tryAcquireAll(eq(7L), org.mockito.ArgumentMatchers.argThat(dimensions ->
                dimensions != null
                        && dimensions.size() == 2
                        && dimensions.stream().anyMatch(d -> "test".equals(d.bucket()))
                        && dimensions.stream().anyMatch(d -> "hourly".equals(d.bucket()))));
        verify(outboxMapper).insert(any(EmailOutbox.class));
    }

    @Test
    void digestMailRendersGroupDirectLinksIntoOutbox() {
        when(mailRateLimiter.tryAcquire(eq(7L), eq("hourly"), anyInt(), eq(Duration.ofHours(1)))).thenReturn(true);
        EmailUnsubscribeToken token = new EmailUnsubscribeToken();
        token.setToken("tok");
        when(unsubscribeService.issue(eq(7L), any())).thenReturn(token);
        ArgumentCaptor<EmailOutbox> captor = ArgumentCaptor.forClass(EmailOutbox.class);

        service.enqueueDigest(new DigestMailTrigger(7L, 12L, 34L, "每日",
                LocalDateTime.of(2026, 11, 26, 0, 0), LocalDateTime.of(2026, 11, 27, 0, 0),
                7, 4, 3, List.of(
                new DigestMailGroup("评论与回复", 3, "有人评论了你的回答", "/questions/22?answerComment=44#answer-33"),
                new DigestMailGroup("举报结果", 1, null, "javascript:alert(1)"))));

        verify(outboxMapper).insert(captor.capture());
        EmailOutbox row = captor.getValue();
        // 合法相对路径拼 baseUrl 后渲染为分组直达链接（HTML + 纯文本同口径）
        assertThat(row.getBodyHtml()).contains(
                "href=\"http://localhost:5173/questions/22?answerComment=44#answer-33\"");
        assertThat(row.getBodyText()).contains(
                "直达：http://localhost:5173/questions/22?answerComment=44#answer-33");
        // 非法 linkPath（伪协议）不渲染链接，样本文案保持纯文本展示
        assertThat(row.getBodyHtml()).doesNotContain("javascript:");
        assertThat(row.getBodyHtml()).contains("举报结果</strong> 1");
        assertThat(row.getDedupeKey()).isEqualTo("D:12");
    }
}

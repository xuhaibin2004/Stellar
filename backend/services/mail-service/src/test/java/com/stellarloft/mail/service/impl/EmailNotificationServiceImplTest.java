package com.stellarloft.mail.service.impl;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.domain.service.MailCategory;
import com.stellarloft.mail.dto.MailTrigger;
import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.map.MailUserDirectoryMapper;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.EmailPreferenceService;
import com.stellarloft.mail.service.EmailSuppressionService;
import com.stellarloft.mail.service.EmailUnsubscribeService;
import com.stellarloft.mail.support.MailRateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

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
    private MailUserDirectoryMapper userDirectoryMapper;
    private EmailSuppressionService suppressionService;
    private MailRateLimiter mailRateLimiter;
    private EmailNotificationServiceImpl service;

    @BeforeEach
    void setUp() {
        preferenceService = mock(EmailPreferenceService.class);
        unsubscribeService = mock(EmailUnsubscribeService.class);
        outboxMapper = mock(EmailOutboxMapper.class);
        userDirectoryMapper = mock(MailUserDirectoryMapper.class);
        suppressionService = mock(EmailSuppressionService.class);
        mailRateLimiter = mock(MailRateLimiter.class);

        MailProperties properties = new MailProperties();
        Clock clock = Clock.fixed(Instant.parse("2026-11-26T04:00:00Z"), ZoneId.of("Asia/Shanghai"));
        properties.setBaseUrl("http://localhost:5173");
        properties.setApiBaseUrl("http://localhost:8080");
        service = new EmailNotificationServiceImpl(preferenceService, unsubscribeService, outboxMapper,
                userDirectoryMapper, properties, suppressionService, mailRateLimiter, clock);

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
}

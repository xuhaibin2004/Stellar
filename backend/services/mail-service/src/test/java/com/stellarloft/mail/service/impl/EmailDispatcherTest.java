package com.stellarloft.mail.service.impl;

import com.stellarloft.mail.config.MailProperties;
import com.stellarloft.mail.domain.service.MailTransport;
import com.stellarloft.mail.domain.service.MailTransportException;
import com.stellarloft.mail.entity.EmailOutbox;
import com.stellarloft.mail.map.EmailOutboxMapper;
import com.stellarloft.mail.client.IdentityMailUserClient;
import com.stellarloft.mail.client.MailUserDirectoryUnavailableException;
import com.stellarloft.mail.map.MailUserView;
import com.stellarloft.mail.service.EmailPreferenceService;
import com.stellarloft.mail.service.EmailSuppressionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailDispatcherTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 12, 0);
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-11-26T04:00:00Z"), ZoneId.of("Asia/Shanghai"));

    private final EmailOutboxMapper outboxMapper = mock(EmailOutboxMapper.class);
    private final IdentityMailUserClient directoryMapper = mock(IdentityMailUserClient.class);
    private final EmailPreferenceService preferenceService = mock(EmailPreferenceService.class);
    private final EmailSuppressionService suppressionService = mock(EmailSuppressionService.class);
    private final MailTransport transport = mock(MailTransport.class);
    private final EmailDeliveryFailureHandler failureHandler = mock(EmailDeliveryFailureHandler.class);
    private final MailProperties properties = new MailProperties();
    private final EmailDispatcher dispatcher = new EmailDispatcher(
            outboxMapper, directoryMapper, preferenceService, suppressionService,
            transport, properties, failureHandler, CLOCK);

    @AfterEach
    void close() {
        dispatcher.close();
    }

    @Test
    void skipsMailForDeletedUserWithClaimGuard() {
        EmailOutbox row = outbox();
        claim(row);
        when(directoryMapper.findById(42L)).thenReturn(Optional.empty());
        when(outboxMapper.markSkipped(eq(1L), anyString(), eq("USER_DELETED"), eq(NOW))).thenReturn(1);

        dispatcher.tick(NOW);

        verify(outboxMapper).markSkipped(eq(1L), anyString(), eq("USER_DELETED"), eq(NOW));
        verifyNoInteractions(transport);
    }

    @Test
    @DisplayName("目录故障（identity 抖动）走可重试分支，绝不把邮件标成 SKIPPED")
    void directoryOutageIsRetriedNotSkipped() {
        EmailOutbox row = outbox();
        claim(row);
        MailUserDirectoryUnavailableException error =
                new MailUserDirectoryUnavailableException(42L, null);
        doThrow(error).when(directoryMapper).findById(42L);
        when(failureHandler.handle(eq(row), anyString(), eq(error), eq(false), eq(NOW)))
                .thenReturn(EmailDeliveryFailureHandler.Result.RETRIED);

        dispatcher.tick(NOW);

        // deliveryStarted=false：还没开始投递，必须走退避重试而不是「结果未知」
        verify(failureHandler).handle(eq(row), anyString(), eq(error), eq(false), eq(NOW));
        verify(outboxMapper, never()).markSkipped(any(), anyString(), anyString(), any());
        verifyNoInteractions(transport);
    }

    @Test
    void startsDeliveryBeforeTransportAndConfirmsWithSameClaim() {
        EmailOutbox row = outbox();
        claim(row);
        when(directoryMapper.findById(42L)).thenReturn(Optional.of(user()));
        when(outboxMapper.markDeliveryStarted(eq(1L), anyString(), eq(NOW))).thenReturn(1);
        when(outboxMapper.markSent(eq(1L), anyString(), eq(NOW))).thenReturn(1);

        dispatcher.tick(NOW);

        var order = inOrder(outboxMapper, transport);
        order.verify(outboxMapper).markDeliveryStarted(eq(1L), anyString(), eq(NOW));
        order.verify(transport).send(any());
        order.verify(outboxMapper).markSent(eq(1L), anyString(), eq(NOW));
        verify(outboxMapper).recoverStuck(NOW);
    }

    @Test
    void staleWorkerCannotStartTransport() {
        EmailOutbox row = outbox();
        claim(row);
        when(directoryMapper.findById(42L)).thenReturn(Optional.of(user()));
        when(outboxMapper.markDeliveryStarted(eq(1L), anyString(), eq(NOW))).thenReturn(0);

        dispatcher.tick(NOW);

        verifyNoInteractions(transport);
        verify(outboxMapper, never()).markSent(any(), anyString(), any());
    }

    @Test
    void rejectedSuccessConfirmationBecomesUnknownWithoutRetry() {
        EmailOutbox row = outbox();
        claim(row);
        when(directoryMapper.findById(42L)).thenReturn(Optional.of(user()));
        when(outboxMapper.markDeliveryStarted(eq(1L), anyString(), eq(NOW))).thenReturn(1);
        when(outboxMapper.markSent(eq(1L), anyString(), eq(NOW))).thenReturn(0);

        dispatcher.tick(NOW);

        verify(outboxMapper).markUnknown(eq(1L), anyString(), eq("DELIVERY_CONFIRMATION_REJECTED"), eq(NOW));
        verify(outboxMapper, never()).markRetry(any(), anyString(), anyString(), any(Integer.class), any(), any(), any());
        verifyNoInteractions(failureHandler);
    }

    @Test
    void uncertainTransportFailureAfterStartBecomesUnknown() {
        EmailOutbox row = outbox();
        claim(row);
        when(directoryMapper.findById(42L)).thenReturn(Optional.of(user()));
        when(outboxMapper.markDeliveryStarted(eq(1L), anyString(), eq(NOW))).thenReturn(1);
        MailTransportException error = new MailTransportException("timeout", new IllegalStateException());
        doThrow(error).when(transport).send(any());
        when(failureHandler.handle(eq(row), anyString(), eq(error), eq(true), eq(NOW)))
                .thenReturn(EmailDeliveryFailureHandler.Result.UNKNOWN);

        dispatcher.tick(NOW);

        verify(failureHandler).handle(eq(row), anyString(), eq(error), eq(true), eq(NOW));
        verify(outboxMapper, never()).markRetry(any(), anyString(), anyString(), any(Integer.class), any(), any(), any());
    }

    @Test
    void singleFailureDoesNotInterruptRemainingBatch() {
        EmailOutbox first = outbox();
        EmailOutbox second = outbox();
        second.setId(2L);
        second.setAttempts(1);
        when(outboxMapper.findPendingIds(NOW, properties.getBatchSize())).thenReturn(List.of(1L, 2L));
        when(outboxMapper.claim(eq(1L), anyString(), eq(NOW), any())).thenReturn(1);
        when(outboxMapper.claim(eq(2L), anyString(), eq(NOW), any())).thenReturn(1);
        when(outboxMapper.selectById(1L)).thenReturn(first);
        when(outboxMapper.selectById(2L)).thenReturn(second);
        when(directoryMapper.findById(42L)).thenReturn(Optional.of(user()));
        when(outboxMapper.markDeliveryStarted(eq(1L), anyString(), eq(NOW))).thenReturn(1);
        when(outboxMapper.markDeliveryStarted(eq(2L), anyString(), eq(NOW))).thenReturn(1);
        when(outboxMapper.markSent(eq(1L), anyString(), eq(NOW))).thenReturn(1);
        when(outboxMapper.markSent(eq(2L), anyString(), eq(NOW))).thenReturn(1);
        doThrow(new MailTransportException("timeout", null)).doNothing().when(transport).send(any());
        when(failureHandler.handle(eq(first), anyString(), any(), eq(true), eq(NOW)))
                .thenThrow(new IllegalStateException("db down"));

        dispatcher.tick(NOW);

        verify(transport, org.mockito.Mockito.times(2)).send(any());
        verify(outboxMapper).markSent(eq(2L), anyString(), eq(NOW));
    }

    @Test
    void scheduledClockUsesShanghaiLocalTime() {
        dispatcher.scheduledTick();
        verify(outboxMapper).findPendingIds(NOW, properties.getBatchSize());
        assertThat(Duration.between(NOW, LocalDateTime.now(CLOCK))).isZero();
    }

    @Test
    void cleanupDrainsBacklogInBatchesUntilAShortBatch() {
        LocalDateTime before = NOW.minusDays(properties.getRetentionDays());
        when(outboxMapper.cleanup(before, EmailDispatcher.CLEANUP_BATCH_SIZE))
                .thenReturn(EmailDispatcher.CLEANUP_BATCH_SIZE)
                .thenReturn(EmailDispatcher.CLEANUP_BATCH_SIZE)
                .thenReturn(7);

        dispatcher.cleanup();

        // 两批满 + 一批不满：删不满一批即停止，不能只删 500 行就收工
        verify(outboxMapper, org.mockito.Mockito.times(3))
                .cleanup(before, EmailDispatcher.CLEANUP_BATCH_SIZE);
    }

    @Test
    void cleanupStopsAtBatchCeilingWhenBacklogIsHuge() {
        when(outboxMapper.cleanup(any(), eq(EmailDispatcher.CLEANUP_BATCH_SIZE)))
                .thenReturn(EmailDispatcher.CLEANUP_BATCH_SIZE);

        dispatcher.cleanup();

        // 每批都满时必须有上限，避免单次定时任务无限占用 DB
        verify(outboxMapper, org.mockito.Mockito.times(EmailDispatcher.CLEANUP_MAX_BATCHES))
                .cleanup(any(), eq(EmailDispatcher.CLEANUP_BATCH_SIZE));
    }

    @Test
    void cleanupDoesNothingWhenNothingExpired() {
        when(outboxMapper.cleanup(any(), eq(EmailDispatcher.CLEANUP_BATCH_SIZE))).thenReturn(0);

        dispatcher.cleanup();

        verify(outboxMapper, org.mockito.Mockito.times(1))
                .cleanup(any(), eq(EmailDispatcher.CLEANUP_BATCH_SIZE));
    }

    @Test
    void deliversRegistrationCodeMailWithoutUserRow() {
        // 注册验证码在账号创建之前发出：user_id 为 NULL，不能按「用户已删除」跳过
        EmailOutbox row = outbox();
        row.setUserId(null);
        row.setCategory("SECURITY");
        row.setTemplateCode("REGISTER_CODE");
        claim(row);
        when(outboxMapper.markDeliveryStarted(eq(1L), anyString(), eq(NOW))).thenReturn(1);
        when(outboxMapper.markSent(eq(1L), anyString(), eq(NOW))).thenReturn(1);

        dispatcher.tick(NOW);

        verifyNoInteractions(directoryMapper);
        verify(transport).send(any());
        verify(outboxMapper).markSent(eq(1L), anyString(), eq(NOW));
    }

    private void claim(EmailOutbox row) {
        when(outboxMapper.findPendingIds(NOW, properties.getBatchSize())).thenReturn(List.of(row.getId()));
        when(outboxMapper.claim(eq(row.getId()), anyString(), eq(NOW),
                eq(NOW.plus(Duration.ofMillis(properties.getLeaseMs()))))).thenReturn(1);
        when(outboxMapper.selectById(row.getId())).thenReturn(row);
    }

    private static MailUserView user() {
        MailUserView view = new MailUserView();
        view.setEmail("a@b.com");
        return view;
    }

    private static EmailOutbox outbox() {
        EmailOutbox row = new EmailOutbox();
        row.setId(1L);
        row.setUserId(42L);
        row.setCategory("TEST");
        row.setTransactional(1);
        row.setToEmail("a@b.com");
        row.setSubject("s");
        row.setBodyText("b");
        row.setStatus("SENDING");
        row.setAttempts(1);
        return row;
    }
}

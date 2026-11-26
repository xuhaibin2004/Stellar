package com.stellarloft.identity.service;

import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.config.PunishmentExpiryProperties;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.outbox.AccountNoticeOutbox;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.moderation.api.SystemOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserPunishmentExpiryServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 12, 0);

    private final UserMapper userMapper = mock(UserMapper.class);
    private final UserSnapshotCache cache = mock(UserSnapshotCache.class);
    private final AuditRecorder auditRecorder = mock(AuditRecorder.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final AccountNoticeOutbox accountNoticeOutbox = mock(AccountNoticeOutbox.class);
    private final PunishmentExpiryProperties properties = new PunishmentExpiryProperties();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-26T04:00:00Z"), ZoneId.of("Asia/Shanghai"));

    private UserPunishmentExpiryService service;

    @BeforeEach
    void setUp() {
        service = new UserPunishmentExpiryService(userMapper, cache, auditRecorder, eventPublisher,
                accountNoticeOutbox, properties, clock);
    }

    // ===== 封禁到期 =====

    @Test
    void expiredBanWritesAuditNotificationAndMailThenInvalidatesCaches() {
        when(userMapper.update(any(), any())).thenReturn(1);

        assertThat(service.expireBanIfNeeded(7L)).isTrue();

        verify(auditRecorder).record(SystemOperator.ID, ModerationAction.USER_AUTO_UNBAN,
                ReportTargetType.USER, 7L, "封禁到期自动解除");
        ArgumentCaptor<AccountPunishmentLiftedEvent> eventCaptor =
                ArgumentCaptor.forClass(AccountPunishmentLiftedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        AccountPunishmentLiftedEvent event = eventCaptor.getValue();
        assertThat(event.recipientId()).isEqualTo(7L);
        assertThat(event.unban()).isTrue();
        assertThat(event.automatic()).isTrue();
        assertThat(event.liftedAt()).isEqualTo(NOW);
        verify(accountNoticeOutbox).append(7L, UserPunishmentExpiryService.NOTICE_ACCOUNT_UNBANNED, NOW);
        verify(cache).evictAfterCommit(7L);
        verify(cache).evictUsernameIndexAfterCommit();
    }

    @Test
    void banNotExpiredOrAlreadyLiftedWritesNothing() {
        when(userMapper.update(any(), any())).thenReturn(0);

        assertThat(service.expireBanIfNeeded(7L)).isFalse();

        verifyNoInteractions(auditRecorder, eventPublisher, accountNoticeOutbox);
        verify(cache, never()).evictAfterCommit(any());
        verify(cache, never()).evictUsernameIndexAfterCommit();
    }

    @Test
    void nullUserIdShortCircuitsWithoutTouchingTheDatabase() {
        assertThat(service.expireBanIfNeeded(null)).isFalse();

        verifyNoInteractions(userMapper, auditRecorder, eventPublisher, accountNoticeOutbox, cache);
    }

    @Test
    void banExpiryHonoursAllThreeToggles() {
        properties.setAuditEnabled(false);
        properties.setNotifyEnabled(false);
        properties.setUnbanEmailEnabled(false);
        when(userMapper.update(any(), any())).thenReturn(1);

        assertThat(service.expireBanIfNeeded(7L)).isTrue();

        verifyNoInteractions(auditRecorder, eventPublisher, accountNoticeOutbox);
        // 缓存驱逐与指标与开关无关：状态确实变了就必须清缓存
        verify(cache).evictAfterCommit(7L);
    }

    @Test
    void systemOperatorIdIsConfigurable() {
        properties.setSystemOperatorId(42L);
        when(userMapper.update(any(), any())).thenReturn(1);

        service.expireBanIfNeeded(7L);

        verify(auditRecorder).record(eq(42L), anyString(), anyString(), anyLong(), anyString());
    }

    // ===== 禁言到期 =====

    @Test
    void expiredMuteWritesAuditAndNotificationButNoMail() {
        when(userMapper.update(any(), any())).thenReturn(1);

        assertThat(service.expireMuteIfNeeded(9L)).isTrue();

        verify(auditRecorder).record(SystemOperator.ID, ModerationAction.USER_AUTO_UNMUTE,
                ReportTargetType.USER, 9L, "禁言到期自动解除");
        ArgumentCaptor<AccountPunishmentLiftedEvent> eventCaptor =
                ArgumentCaptor.forClass(AccountPunishmentLiftedEvent.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().unban()).isFalse();
        assertThat(eventCaptor.getValue().recipientId()).isEqualTo(9L);
        // 禁言不影响 brief / 等级 / 用户名索引，也不发邮件
        verify(accountNoticeOutbox, never()).append(any(), anyString(), any());
        verifyNoInteractions(cache);
    }

    @Test
    void muteNotExpiredWritesNothing() {
        when(userMapper.update(any(), any())).thenReturn(0);

        assertThat(service.expireMuteIfNeeded(9L)).isFalse();

        verifyNoInteractions(auditRecorder, eventPublisher, accountNoticeOutbox, cache);
    }

    // ===== 事务语义 =====

    @Test
    void bothPathsRunInIndependentWriteTransactions() throws Exception {
        for (String method : new String[]{"expireBanIfNeeded", "expireMuteIfNeeded"}) {
            Transactional annotation = UserPunishmentExpiryService.class
                    .getMethod(method, Long.class)
                    .getAnnotation(Transactional.class);

            assertThat(annotation).as(method).isNotNull();
            assertThat(annotation.propagation()).as(method).isEqualTo(Propagation.REQUIRES_NEW);
        }
    }
}

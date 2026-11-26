package com.stellarloft.identity.service;

import com.stellarloft.common.redis.RedisLeaseLock;
import com.stellarloft.identity.config.PunishmentExpiryProperties;
import com.stellarloft.identity.map.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserPunishmentExpiryJobTest {

    private final UserMapper userMapper = mock(UserMapper.class);
    private final UserPunishmentExpiryService expiryService = mock(UserPunishmentExpiryService.class);
    private final PunishmentExpiryProperties properties = new PunishmentExpiryProperties();
    @SuppressWarnings("unchecked")
    private final ObjectProvider<RedisLeaseLock> lockProvider = mock(ObjectProvider.class);
    private final RedisLeaseLock leaseLock = mock(RedisLeaseLock.class);
    private final RedisLeaseLock.Lease lease = mock(RedisLeaseLock.Lease.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-26T04:00:00Z"), ZoneId.of("Asia/Shanghai"));

    private final UserPunishmentExpiryJob job = new UserPunishmentExpiryJob(
            userMapper, expiryService, properties, lockProvider, clock);

    @BeforeEach
    void setUp() {
        properties.setBatchSize(2);
        properties.setMaxBatches(10);
        // 默认「没有 Redis」：单机 / 测试环境必须照常解除
        when(lockProvider.getIfAvailable()).thenReturn(null);
        when(userMapper.selectExpiredMuteIds(any(), anyLong(), anyInt())).thenReturn(List.of());
        when(expiryService.expireBanIfNeeded(any())).thenReturn(true);
        when(expiryService.expireMuteIfNeeded(any())).thenReturn(true);
    }

    @Test
    void drainsAllBatchesByCursorWithoutRepeatingIds() {
        // 5 条：batchSize=2 → 3 批（2 + 2 + 1），第三批不足一批即结束
        when(userMapper.selectExpiredBanIds(any(), anyLong(), eq(2)))
                .thenReturn(List.of(1L, 2L), List.of(3L, 4L), List.of(5L));

        job.sweep();

        ArgumentCaptor<Long> cursorCaptor = ArgumentCaptor.forClass(Long.class);
        verify(userMapper, times(3)).selectExpiredBanIds(any(), cursorCaptor.capture(), eq(2));
        // 游标必须单调推进：0 → 2 → 4
        assertThat(cursorCaptor.getAllValues()).containsExactly(0L, 2L, 4L);
        for (long id = 1L; id <= 5L; id++) {
            verify(expiryService).expireBanIfNeeded(id);
        }
    }

    @Test
    void stopsAtMaxBatchesAndLeavesTheRestForNextRun() {
        properties.setBatchSize(1);
        properties.setMaxBatches(2);
        when(userMapper.selectExpiredBanIds(any(), anyLong(), eq(1))).thenReturn(List.of(1L), List.of(2L));

        job.sweep();

        verify(userMapper, times(2)).selectExpiredBanIds(any(), anyLong(), eq(1));
        verify(expiryService).expireBanIfNeeded(1L);
        verify(expiryService).expireBanIfNeeded(2L);
        verify(expiryService, never()).expireBanIfNeeded(3L);
    }

    @Test
    void singleFailureDoesNotSkipRemainingIdsInTheSameBatch() {
        properties.setBatchSize(10);
        when(userMapper.selectExpiredBanIds(any(), anyLong(), anyInt())).thenReturn(List.of(1L, 2L, 3L));
        when(expiryService.expireBanIfNeeded(2L)).thenThrow(new IllegalStateException("db blip"));

        assertThatCode(job::sweep).doesNotThrowAnyException();

        verify(expiryService).expireBanIfNeeded(1L);
        verify(expiryService).expireBanIfNeeded(3L);
        // 禁言清扫不受封禁批次里的单条异常影响
        verify(userMapper).selectExpiredMuteIds(any(), anyLong(), anyInt());
    }

    @Test
    void runsWithoutRedisBecauseExpiryMustNotStall() {
        when(userMapper.selectExpiredBanIds(any(), anyLong(), anyInt())).thenReturn(List.of(1L));

        job.sweep();

        verify(expiryService).expireBanIfNeeded(1L);
        verifyNoInteractions(leaseLock);
    }

    @Test
    void skipsWhenAnotherInstanceHoldsTheLease() {
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(UserPunishmentExpiryJob.LOCK_KEY, Duration.ofMinutes(2)))
                .thenReturn(Optional.empty());

        job.sweep();

        verifyNoInteractions(userMapper, expiryService);
    }

    @Test
    void degradesToUnlockedRunWhenRedisThrows() {
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(any(), any())).thenThrow(new IllegalStateException("redis down"));
        when(userMapper.selectExpiredBanIds(any(), anyLong(), anyInt())).thenReturn(List.of(1L));

        assertThatCode(job::sweep).doesNotThrowAnyException();

        verify(expiryService).expireBanIfNeeded(1L);
    }

    @Test
    void acquiresAndReleasesLeaseAndRenewsBetweenFullBatches() {
        properties.setBatchSize(1);
        properties.setMaxBatches(2);
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(any(), any())).thenReturn(Optional.of(lease));
        when(lease.renew()).thenReturn(true);
        when(userMapper.selectExpiredBanIds(any(), anyLong(), eq(1))).thenReturn(List.of(1L), List.of(2L));

        job.sweep();

        verify(lease).renew();
        verify(lease).close();
    }

    @Test
    void abortsRemainingBatchesWhenLeaseRenewalFails() {
        properties.setBatchSize(1);
        properties.setMaxBatches(5);
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(any(), any())).thenReturn(Optional.of(lease));
        when(lease.renew()).thenReturn(false);
        when(userMapper.selectExpiredBanIds(any(), anyLong(), eq(1))).thenReturn(List.of(1L), List.of(2L));

        assertThatCode(job::sweep).doesNotThrowAnyException();

        verify(expiryService).expireBanIfNeeded(1L);
        verify(expiryService, never()).expireBanIfNeeded(2L);
        // 丢锁后不再继续禁言清扫
        verify(userMapper, never()).selectExpiredMuteIds(any(), anyLong(), anyInt());
        verify(lease).close();
    }

    @Test
    void disabledSwitchTouchesNothing() {
        properties.setEnabled(false);

        job.sweep();

        verifyNoInteractions(userMapper, expiryService, lockProvider);
    }

    @Test
    void muteSweepUsesTheSameCursorAndHandler() {
        properties.setBatchSize(10);
        when(userMapper.selectExpiredMuteIds(any(), anyLong(), anyInt())).thenReturn(List.of(7L, 8L));

        job.sweep();

        verify(expiryService).expireMuteIfNeeded(7L);
        verify(expiryService).expireMuteIfNeeded(8L);
    }

    @Test
    void muteQueryFailureDoesNotUndoTheBanSweep() {
        when(userMapper.selectExpiredMuteIds(any(), anyLong(), anyInt()))
                .thenThrow(new org.springframework.dao.DataAccessException("boom") {
                });
        when(userMapper.selectExpiredBanIds(any(), anyLong(), anyInt())).thenReturn(List.of(1L));

        assertThatCode(job::sweep).doesNotThrowAnyException();

        verify(expiryService).expireBanIfNeeded(1L);
    }

    @Test
    void usesInjectedClockForTheScanTimestamp() {
        when(userMapper.selectExpiredBanIds(any(), anyLong(), anyInt())).thenReturn(List.of());

        job.sweep();

        ArgumentCaptor<LocalDateTime> nowCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(userMapper).selectExpiredBanIds(nowCaptor.capture(), anyLong(), anyInt());
        assertThat(nowCaptor.getValue()).isEqualTo(LocalDateTime.of(2026, 11, 26, 12, 0));
    }
}

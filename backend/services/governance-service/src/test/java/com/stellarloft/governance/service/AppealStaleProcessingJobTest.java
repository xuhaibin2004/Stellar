package com.stellarloft.governance.service;

import com.stellarloft.common.redis.RedisLeaseLock;
import com.stellarloft.governance.map.AppealMapper;
import com.stellarloft.governance.support.TestObjectProviders;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link AppealStaleProcessingJob} 单测（与 {@code AnnouncementPublishJobTest} 同口径）：
 * 租约三态、固定时钟下的 staleBefore 计算、异常隔离与租约释放。
 *
 * <p>真实 {@code UPDATE ... WHERE status='PROCESSING' AND updated_at < ?} 的语义
 * 由 {@code AppealMapperTest#releaseStaleProcessingOnlyHitsTimedOutRows} 用 H2 验证。
 */
class AppealStaleProcessingJobTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 3, 1, 12, 0);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-01T04:00:00Z"), ZONE);
    private static final int STALE_MINUTES = 5;

    private final AppealMapper appealMapper = mock(AppealMapper.class);
    private final RedisLeaseLock leaseLock = mock(RedisLeaseLock.class);
    private final RedisLeaseLock.Lease lease = mock(RedisLeaseLock.Lease.class);

    private AppealStaleProcessingJob job(ObjectProvider<RedisLeaseLock> provider) {
        return new AppealStaleProcessingJob(appealMapper, provider, STALE_MINUTES, CLOCK);
    }

    @Test
    void runsLocklessWhenRedisIsDisabled() {
        when(appealMapper.releaseStaleProcessing(any(), any())).thenReturn(2);

        job(TestObjectProviders.empty()).sweep();

        // 固定时钟：staleBefore = NOW - 5min，now = NOW
        verify(appealMapper).releaseStaleProcessing(NOW.minusMinutes(STALE_MINUTES), NOW);
    }

    @Test
    void runsWithLeaseAndReleasesIt() {
        when(leaseLock.tryAcquire(AppealStaleProcessingJob.LOCK_KEY, Duration.ofMinutes(2)))
                .thenReturn(Optional.of(lease));
        when(appealMapper.releaseStaleProcessing(any(), any())).thenReturn(0);

        job(TestObjectProviders.of(leaseLock)).sweep();

        verify(appealMapper).releaseStaleProcessing(NOW.minusMinutes(STALE_MINUTES), NOW);
        verify(lease).close();
    }

    @Test
    void skipsWhenAnotherInstanceHoldsTheLease() {
        when(leaseLock.tryAcquire(AppealStaleProcessingJob.LOCK_KEY, Duration.ofMinutes(2)))
                .thenReturn(Optional.empty());

        job(TestObjectProviders.of(leaseLock)).sweep();

        verifyNoInteractions(appealMapper);
    }

    @Test
    void degradesToLocklessWhenLeaseAcquireThrows() {
        when(leaseLock.tryAcquire(any(), any())).thenThrow(new IllegalStateException("redis down"));
        when(appealMapper.releaseStaleProcessing(any(), any())).thenReturn(1);

        job(TestObjectProviders.of(leaseLock)).sweep();

        // Redis 抖动不阻断回收：降级无锁执行，且没有租约需要关闭
        verify(appealMapper).releaseStaleProcessing(NOW.minusMinutes(STALE_MINUTES), NOW);
        verify(lease, never()).close();
    }

    @Test
    void swallowsRuntimeExceptionSoSchedulerKeepsRunning() {
        when(appealMapper.releaseStaleProcessing(any(), any())).thenThrow(new IllegalStateException("db down"));

        // 异常不得冒到调度器
        assertThatCode(() -> job(TestObjectProviders.empty()).sweep()).doesNotThrowAnyException();
    }

    @Test
    void releasesLeaseEvenWhenSweepFails() {
        when(leaseLock.tryAcquire(AppealStaleProcessingJob.LOCK_KEY, Duration.ofMinutes(2)))
                .thenReturn(Optional.of(lease));
        when(appealMapper.releaseStaleProcessing(any(), any())).thenThrow(new IllegalStateException("db down"));

        job(TestObjectProviders.of(leaseLock)).sweep();

        verify(lease).close();
        verify(appealMapper).releaseStaleProcessing(eq(NOW.minusMinutes(STALE_MINUTES)), eq(NOW));
    }
}

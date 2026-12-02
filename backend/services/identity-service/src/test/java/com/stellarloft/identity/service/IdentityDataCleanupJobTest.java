package com.stellarloft.identity.service;

import com.stellarloft.common.redis.RedisLeaseLock;
import com.stellarloft.identity.map.LoginAuditMapper;
import com.stellarloft.identity.map.UserTokenMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IdentityDataCleanupJobTest {

    /** Asia/Shanghai 固定时钟：清理 cutoff 由时钟决定，断言精确值（文档 5.3 时区统一） */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 3, 20);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final UserTokenMapper userTokenMapper = mock(UserTokenMapper.class);
    private final LoginAuditMapper loginAuditMapper = mock(LoginAuditMapper.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<RedisLeaseLock> lockProvider = mock(ObjectProvider.class);
    private final RedisLeaseLock leaseLock = mock(RedisLeaseLock.class);
    private final RedisLeaseLock.Lease lease = mock(RedisLeaseLock.Lease.class);
    private final IdentityDataCleanupJob job = new IdentityDataCleanupJob(
            userTokenMapper, loginAuditMapper, lockProvider, Clock.fixed(
            NOW.atZone(ZONE).toInstant(), ZONE));

    @Test
    void deletesExpiredAndRevokedTokensAndOldAudits() {
        stubLease();

        job.cleanup();

        verify(userTokenMapper).deleteExpired(eq(NOW.minusDays(7)), eq(500));
        verify(userTokenMapper).deleteRevoked(eq(NOW.minusDays(7)), eq(500));
        verify(loginAuditMapper).deleteOlderThan(eq(NOW.minusDays(30)), eq(500));
        verify(lease).close();
    }

    @Test
    void loopsFiniteBatchesAndRenewsBetweenFullBatches() {
        stubLease();
        when(userTokenMapper.deleteExpired(any(), anyInt())).thenReturn(500, 500, 1);

        job.cleanup();

        verify(userTokenMapper, times(3)).deleteExpired(any(), eq(500));
        verify(lease, times(2)).renew();
    }

    @Test
    void keepsRunningWhenTokenCleanupFails() {
        stubLease();
        when(userTokenMapper.deleteExpired(any(), anyInt())).thenThrow(new RuntimeException("db down"));

        assertThatCode(job::cleanup).doesNotThrowAnyException();

        verify(loginAuditMapper).deleteOlderThan(any(), eq(500));
    }

    @Test
    void skipsAllDeletesWhenRedisUnavailable() {
        when(lockProvider.getIfAvailable()).thenReturn(null);

        job.cleanup();

        verifyNoInteractions(userTokenMapper, loginAuditMapper);
    }

    @Test
    void skipsAllDeletesWhenAnotherInstanceOwnsLease() {
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(any(), any())).thenReturn(Optional.empty());

        job.cleanup();

        verifyNoInteractions(userTokenMapper, loginAuditMapper);
    }

    @Test
    void stopsFollowingCategoriesWhenLeaseRenewalFails() {
        stubLease();
        when(userTokenMapper.deleteExpired(any(), anyInt())).thenReturn(500);
        when(lease.renew()).thenReturn(false);

        job.cleanup();

        verify(userTokenMapper, never()).deleteRevoked(any(), anyInt());
        verifyNoInteractions(loginAuditMapper);
        verify(lease).close();
    }

    private void stubLease() {
        ReflectionTestUtils.setField(job, "tokenRetentionDays", 7);
        ReflectionTestUtils.setField(job, "auditRetentionDays", 30);
        ReflectionTestUtils.setField(job, "batchSize", 500);
        ReflectionTestUtils.setField(job, "maxBatches", 3);
        ReflectionTestUtils.setField(job, "lockTtl", Duration.ofMinutes(5));
        when(lockProvider.getIfAvailable()).thenReturn(leaseLock);
        when(leaseLock.tryAcquire(eq("stellar:identity:data-cleanup:lock"), eq(Duration.ofMinutes(5))))
                .thenReturn(Optional.of(lease));
        when(lease.renew()).thenReturn(true);
    }
}

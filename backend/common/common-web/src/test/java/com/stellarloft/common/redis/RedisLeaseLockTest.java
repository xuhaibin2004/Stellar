package com.stellarloft.common.redis;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisLeaseLockTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final RedisLeaseLock lock = new RedisLeaseLock(redis);

    @Test
    @SuppressWarnings("unchecked")
    void redisFailureClosesAcquisitionAndRenewal() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(eq("lock"), anyString(), eq(Duration.ofSeconds(30))))
                .thenThrow(new IllegalStateException("redis unavailable")).thenReturn(true);
        assertThat(lock.tryAcquire("lock", Duration.ofSeconds(30))).isEmpty();
        var lease = lock.tryAcquire("lock", Duration.ofSeconds(30)).orElseThrow();
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("redis unavailable"));
        assertThat(lease.renew()).isFalse();
    }

    @Test
    void localLeaseIsExclusiveAndExpiredOwnerCannotRenewOrReleaseItsSuccessor() {
        var local = new InMemoryLeaseLock();
        var first = local.tryAcquire("lock", Duration.ofSeconds(2)).orElseThrow();
        assertThat(local.tryAcquire("lock", Duration.ofSeconds(2))).isEmpty();
        first.close();
        var expired = local.tryAcquire("lock", Duration.ofNanos(1)).orElseThrow();
        assertThat(expired.renew()).isFalse();
        try (var successor = local.tryAcquire("lock", Duration.ofSeconds(2)).orElseThrow()) {
            expired.close();
            assertThat(local.tryAcquire("lock", Duration.ofSeconds(2))).isEmpty();
            assertThat(successor.renew()).isTrue();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void acquiresWithNxPxAndReleasesOnlyOnceWithOwner() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(eq("lock"), anyString(), eq(Duration.ofSeconds(30)))).thenReturn(true);
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L);

        RedisLeaseLock.Lease lease = lock.tryAcquire("lock", Duration.ofSeconds(30)).orElseThrow();
        lease.release();
        lease.release();

        verify(values).setIfAbsent(eq("lock"), anyString(), eq(Duration.ofSeconds(30)));
        verify(redis, times(1)).execute(any(RedisScript.class), eq(List.of("lock")), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void renewUsesOwnerAndReturnsFalseWhenLeaseLost() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(eq("lock"), anyString(), eq(Duration.ofSeconds(30)))).thenReturn(true);
        when(redis.execute(any(RedisScript.class), anyList(), anyString(), anyString())).thenReturn(0L);

        RedisLeaseLock.Lease lease = lock.tryAcquire("lock", Duration.ofSeconds(30)).orElseThrow();

        assertThat(lease.renew()).isFalse();
        verify(redis).execute(any(RedisScript.class), eq(List.of("lock")), anyString(), eq("30000"));
    }
}

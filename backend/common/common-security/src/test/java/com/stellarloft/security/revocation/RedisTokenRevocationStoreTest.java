package com.stellarloft.security.revocation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisTokenRevocationStoreTest {

    private StringRedisTemplate redis;
    private ValueOperations<String, String> values;
    private RedisTokenRevocationStore store;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        store = new RedisTokenRevocationStore(redis);
    }

    @Test
    void sessionRevocationUsesDedicatedKeyWithTtl() {
        store.revokeSession("session-1", Duration.ofMinutes(30));

        verify(values).set("auth:session:revoked:session-1", "1", Duration.ofMinutes(30));
    }

    @Test
    void sessionRevocationIsCheckedByKeyExistence() {
        when(redis.hasKey("auth:session:revoked:session-1")).thenReturn(true);

        assertThat(store.isSessionRevoked("session-1")).isTrue();
        assertThat(store.isSessionRevoked("session-2")).isFalse();
    }

    @Test
    void challengeConsumptionIsFailClosedWhenRedisThrows() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new IllegalStateException("redis down"));

        assertThat(store.markChallengeUsed("challenge-1", Duration.ofMinutes(5))).isFalse();
    }

    @Test
    void challengeConsumptionRejectsMissingJtiOrNonPositiveTtl() {
        assertThat(store.markChallengeUsed(null, Duration.ofMinutes(5))).isFalse();
        assertThat(store.markChallengeUsed("challenge-1", Duration.ZERO)).isFalse();
        assertThat(store.markChallengeUsed("challenge-1", Duration.ofSeconds(-1))).isFalse();
        assertThat(store.markChallengeUsed("challenge-1", null)).isFalse();
    }

    @Test
    void challengeConsumptionReturnsFalseWhenAlreadyUsed() {
        when(values.setIfAbsent("auth:2fa:challenge_used:challenge-1", "1", Duration.ofMinutes(5)))
                .thenReturn(false);

        assertThat(store.markChallengeUsed("challenge-1", Duration.ofMinutes(5))).isFalse();
    }

    @Test
    void revokeAllWritesTruncatedMinIatWithTtl() {
        store.revokeAll(7L, Duration.ofMinutes(30));

        ArgumentCaptor<String> value = ArgumentCaptor.forClass(String.class);
        verify(values).set(org.mockito.ArgumentMatchers.startsWith("auth:user:min_iat:7"),
                value.capture(), org.mockito.ArgumentMatchers.eq(Duration.ofMinutes(30)));
        // iat 秒级截断：必须是整秒的 epoch millis
        assertThat(Long.parseLong(value.getValue()) % 1000L).isZero();
    }

    @Test
    void blacklistWritesJtiKeyWithTtl() {
        store.blacklist("jti-1", Duration.ofMinutes(5));

        verify(values).set("auth:jwt:blacklist:jti-1", "1", Duration.ofMinutes(5));
    }

    @Test
    void isIssuedBeforeRevocationComparesAgainstStoredMinIat() {
        when(values.get(org.mockito.ArgumentMatchers.startsWith("auth:user:min_iat:7")))
                .thenReturn("1700000000000");

        assertThat(store.isIssuedBeforeRevocation(7L, java.time.Instant.ofEpochMilli(1699999999000L))).isTrue();
        assertThat(store.isIssuedBeforeRevocation(7L, java.time.Instant.ofEpochMilli(1700000001000L))).isFalse();
        assertThat(store.isIssuedBeforeRevocation(null, java.time.Instant.now())).isFalse();
        assertThat(store.isIssuedBeforeRevocation(7L, null)).isFalse();
    }

    @Test
    void nullTtlIsTreatedAsNoOpInsteadOfThrowingNpe() {
        // 原实现在 ttl.isNegative() 处直接 NPE，会把登出 / 改密的调用方一起打挂
        store.revokeAll(7L, null);
        store.blacklist("jti-1", null);

        verify(values, org.mockito.Mockito.never())
                .set(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any(Duration.class));
    }

    @Test
    void redisFailureDegradesToNotRevokedInsteadOfPropagating() {
        org.mockito.Mockito.doThrow(new IllegalStateException("redis down")).when(values)
                .set(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any(Duration.class));
        when(redis.hasKey(org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new IllegalStateException("redis down"));

        // 普通吊销失败只降级（token 仍会自然过期），不能 fail-closed 把所有请求打成 401
        store.revokeAll(7L, Duration.ofMinutes(30));
        store.blacklist("jti-1", Duration.ofMinutes(5));
        store.revokeSession("session-1", Duration.ofMinutes(5));
        assertThat(store.isBlacklisted("jti-1")).isFalse();
        assertThat(store.isSessionRevoked("session-1")).isFalse();
    }
}

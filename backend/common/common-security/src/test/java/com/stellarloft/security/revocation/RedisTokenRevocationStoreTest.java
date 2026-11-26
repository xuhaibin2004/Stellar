package com.stellarloft.security.revocation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
}

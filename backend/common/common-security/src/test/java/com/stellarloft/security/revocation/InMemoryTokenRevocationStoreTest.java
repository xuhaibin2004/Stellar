package com.stellarloft.security.revocation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryTokenRevocationStoreTest {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    private MutableClock clock;
    private InMemoryTokenRevocationStore store;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(START);
        store = new InMemoryTokenRevocationStore(clock);
    }

    @Test
    void revokesTokensIssuedBeforeTheRevocationInstant() {
        Instant oldTokenIssuedAt = clock.instant().minus(Duration.ofMinutes(10));
        Instant newTokenIssuedAt = clock.instant().plus(Duration.ofMinutes(1));

        store.revokeAll(7L, Duration.ofMinutes(30));

        assertThat(store.isIssuedBeforeRevocation(7L, oldTokenIssuedAt)).isTrue();
        assertThat(store.isIssuedBeforeRevocation(7L, newTokenIssuedAt)).isFalse();
        // 其他用户不受影响
        assertThat(store.isIssuedBeforeRevocation(8L, oldTokenIssuedAt)).isFalse();
    }

    @Test
    void revocationExpiresWithItsTtl() {
        Instant oldTokenIssuedAt = clock.instant().minus(Duration.ofMinutes(10));
        store.revokeAll(7L, Duration.ofMinutes(30));

        clock.advance(Duration.ofMinutes(31));

        // min_iat 已过期：那时签发的 token 自己也早过期了，不再需要判定
        assertThat(store.isIssuedBeforeRevocation(7L, oldTokenIssuedAt)).isFalse();
    }

    @Test
    void blacklistHitsUntilItsTtlExpires() {
        store.blacklist("jti-1", Duration.ofMinutes(5));

        assertThat(store.isBlacklisted("jti-1")).isTrue();
        assertThat(store.isBlacklisted("jti-2")).isFalse();

        clock.advance(Duration.ofMinutes(6));
        assertThat(store.isBlacklisted("jti-1")).isFalse();
    }

    @Test
    void sessionRevocationHitsUntilItsTtlExpires() {
        store.revokeSession("session-1", Duration.ofMinutes(30));

        assertThat(store.isSessionRevoked("session-1")).isTrue();
        assertThat(store.isSessionRevoked("session-2")).isFalse();

        clock.advance(Duration.ofMinutes(31));
        assertThat(store.isSessionRevoked("session-1")).isFalse();
    }

    @Test
    void challengeCanOnlyBeMarkedUsedOnce() {
        assertThat(store.markChallengeUsed("challenge-1", Duration.ofMinutes(5))).isTrue();
        assertThat(store.markChallengeUsed("challenge-1", Duration.ofMinutes(5))).isFalse();
        // 不同挑战互不影响
        assertThat(store.markChallengeUsed("challenge-2", Duration.ofMinutes(5))).isTrue();
    }

    @Test
    void challengeMarkCanBeReusedAfterExpiry() {
        store.markChallengeUsed("challenge-1", Duration.ofMinutes(5));

        clock.advance(Duration.ofMinutes(6));

        assertThat(store.markChallengeUsed("challenge-1", Duration.ofMinutes(5))).isTrue();
    }

    @Test
    void ignoresNullOrExpiredTtl() {
        store.blacklist(null, Duration.ofMinutes(5));
        store.blacklist("jti-1", Duration.ZERO);
        store.revokeAll(null, Duration.ofMinutes(5));

        assertThat(store.isBlacklisted(null)).isFalse();
        assertThat(store.isBlacklisted("jti-1")).isFalse();
        assertThat(store.isIssuedBeforeRevocation(null, clock.instant())).isFalse();
        // 挑战令牌 fail-closed：参数缺失 / TTL 非正一律按已使用处理
        assertThat(store.markChallengeUsed(null, Duration.ofMinutes(5))).isFalse();
        assertThat(store.markChallengeUsed("challenge-zero", Duration.ZERO)).isFalse();
        assertThat(store.markChallengeUsed("challenge-negative", Duration.ofSeconds(-1))).isFalse();
    }

    @Test
    void nullTtlIsTreatedAsNoOpInsteadOfThrowingNpe() {
        // 原实现在 ttl.isNegative() 处直接 NPE；吊销失败只应降级，不应炸掉调用方（登出 / 改密）
        store.revokeAll(7L, null);
        store.blacklist("jti-1", null);

        assertThat(store.isBlacklisted("jti-1")).isFalse();
        assertThat(store.isIssuedBeforeRevocation(7L, clock.instant().minus(Duration.ofMinutes(1)))).isFalse();
        assertThat(store.size()).isZero();
    }

    @Test
    void expiredEntriesAreSweptWithoutReadingTheSameKeyAgain() {
        store.blacklist("jti-1", Duration.ofMinutes(1));
        store.revokeSession("session-1", Duration.ofMinutes(1));
        store.markChallengeUsed("challenge-1", Duration.ofMinutes(1));
        assertThat(store.size()).isEqualTo(3);

        clock.advance(Duration.ofMinutes(2));
        store.blacklist("jti-2", Duration.ofMinutes(1));

        assertThat(store.size()).isEqualTo(1);
    }

    /** 可手动推进的时钟，避免测试里 sleep */
    private static final class MutableClock extends Clock {

        private Instant instant;
        private final ZoneId zone = ZoneOffset.UTC;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}

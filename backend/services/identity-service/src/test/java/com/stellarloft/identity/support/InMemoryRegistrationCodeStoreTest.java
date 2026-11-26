package com.stellarloft.identity.support;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryRegistrationCodeStoreTest {

    private static final String KEY = "key-1";
    private static final String HASH = "hash-1";
    private static final Duration TTL = Duration.ofMinutes(10);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-26T04:00:00Z"));
    private final InMemoryRegistrationCodeStore store = new InMemoryRegistrationCodeStore(clock);

    @Test
    void matchedCodeStaysUsableForRetryAfterConflict() {
        store.save(KEY, HASH, TTL);

        assertThat(store.verify(KEY, HASH, 5)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MATCHED);
        // 成功不删除：用户名冲突后允许用同一个正确码重试
        assertThat(store.verify(KEY, HASH, 5)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MATCHED);
    }

    @Test
    void mismatchedCodeCountsDownAndInvalidatesAtLimit() {
        store.save(KEY, HASH, TTL);

        assertThat(store.verify(KEY, "wrong-1", 2)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MISMATCHED);
        assertThat(store.verify(KEY, "wrong-2", 2)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MISMATCHED);
        // 达到上限即作废：即使随后给出正确码也视为不存在
        assertThat(store.verify(KEY, HASH, 2)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MISSING);
    }

    @Test
    void expiredCodeIsTreatedAsMissing() {
        store.save(KEY, HASH, TTL);

        clock.plus(Duration.ofMinutes(10).plusSeconds(1));

        assertThat(store.verify(KEY, HASH, 5)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MISSING);
    }

    @Test
    void saveOverwritesPreviousCodeAndConsumeRemovesIt() {
        store.save(KEY, HASH, TTL);
        store.save(KEY, "hash-2", TTL);

        assertThat(store.verify(KEY, HASH, 5)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MISMATCHED);
        assertThat(store.verify(KEY, "hash-2", 5)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MATCHED);

        store.consume(KEY);
        assertThat(store.verify(KEY, "hash-2", 5)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MISSING);
        // 幂等：重复删除不抛
        store.consume(KEY);
    }

    @Test
    void unknownKeyIsMissing() {
        assertThat(store.verify("absent", HASH, 5)).isEqualTo(RegistrationCodeStore.VerifyOutcome.MISSING);
    }

    /** 可推进的固定时钟：避免测试里 Thread.sleep */
    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void plus(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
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

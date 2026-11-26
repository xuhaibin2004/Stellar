package com.stellarloft.common.cache;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryCacheStoreTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final InMemoryCacheStore store = new InMemoryCacheStore(clock);

    @Test
    void putThenGet() {
        store.put("k", "v", Duration.ofMinutes(1));

        assertThat(store.get("k")).contains("v");
    }

    @Test
    void expiresAfterTtl() {
        store.put("k", "v", Duration.ofSeconds(30));
        clock.advance(Duration.ofSeconds(31));

        assertThat(store.get("k")).isEmpty();
    }

    @Test
    void putWithNonPositiveTtlRemovesExistingKey() {
        store.put("k", "v", Duration.ofMinutes(1));
        store.put("k", "v2", Duration.ZERO);

        assertThat(store.get("k")).isEmpty();
    }

    @Test
    void incrementCreatesEntryWhenAbsent() {
        assertThat(store.increment("n")).isEqualTo(1L);
        assertThat(store.increment("n")).isEqualTo(2L);
    }

    @Test
    void incrementKeepsExistingTtl() {
        store.put("n", "5", Duration.ofSeconds(30));
        store.increment("n");
        clock.advance(Duration.ofSeconds(31));

        assertThat(store.get("n")).isEmpty();
    }

    @Test
    void incrementCounterHasDefaultTtl() {
        store.increment("n");
        clock.advance(Duration.ofHours(25));

        assertThat(store.get("n")).isEmpty();
    }

    @Test
    void sweepRemovesExpiredKeysThatAreNeverReadAgain() {
        store.put("old", "v", Duration.ofSeconds(1));
        clock.advance(Duration.ofMinutes(2));
        store.put("new", "v", Duration.ofMinutes(1));

        assertThat(store.size()).isEqualTo(1);
    }

    @Test
    void evictRemovesKey() {
        store.put("k", "v", Duration.ofMinutes(1));
        store.evict("k");

        assertThat(store.get("k")).isEmpty();
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        private void advance(Duration duration) {
            now = now.plus(duration);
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
            return now;
        }
    }
}

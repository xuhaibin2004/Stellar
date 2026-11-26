package com.stellarloft.content.support.view;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryViewDeduperTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final InMemoryViewDeduper deduper = new InMemoryViewDeduper(clock);

    @Test
    void firstViewIsAcceptedAndSecondIsRejected() {
        assertThat(deduper.markFirstView("k", Duration.ofHours(24))).isTrue();
        assertThat(deduper.markFirstView("k", Duration.ofHours(24))).isFalse();
    }

    @Test
    void markerExpiresAfterTtl() {
        deduper.markFirstView("k", Duration.ofMinutes(10));
        clock.advance(Duration.ofMinutes(11));

        assertThat(deduper.markFirstView("k", Duration.ofMinutes(10))).isTrue();
    }

    @Test
    void differentKeysAreIndependent() {
        assertThat(deduper.markFirstView("a", Duration.ofHours(24))).isTrue();
        assertThat(deduper.markFirstView("b", Duration.ofHours(24))).isTrue();
    }

    @Test
    void expiredKeysAreSweptWithoutWaitingForSameKeyAccess() {
        deduper.markFirstView("old", Duration.ofSeconds(1));
        clock.advance(Duration.ofMinutes(2));
        deduper.markFirstView("new", Duration.ofSeconds(1));

        assertThat(deduper.size()).isEqualTo(1);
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

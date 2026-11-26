package com.stellarloft.common.redis;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class InMemorySlidingWindowTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final InMemorySlidingWindow window = new InMemorySlidingWindow(clock);

    @Test
    void concurrentAcquireNeverExceedsLimit() throws InterruptedException {
        int threads = 20;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger acquired = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        if (window.tryAcquire("k", 5, Duration.ofSeconds(60))) {
                            acquired.incrementAndGet();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            done.await();
        } finally {
            pool.shutdownNow();
        }

        assertThat(acquired.get()).isEqualTo(5);
    }

    @Test
    void multiKeyAcquireIsAtomicAndDoesNotPolluteOnRejection() {
        assertThat(window.tryAcquireAll(List.of(
                new InMemorySlidingWindow.LimitRule("a", 2, Duration.ofSeconds(60)),
                new InMemorySlidingWindow.LimitRule("b", 1, Duration.ofSeconds(60))))).isTrue();

        assertThat(window.tryAcquireAll(List.of(
                new InMemorySlidingWindow.LimitRule("a", 2, Duration.ofSeconds(60)),
                new InMemorySlidingWindow.LimitRule("b", 1, Duration.ofSeconds(60))))).isFalse();

        assertThat(window.count("a", Duration.ofSeconds(60))).isEqualTo(1L);
    }

    @Test
    void expiredKeysAreSweptWithoutWaitingForSameKeyAccess() {
        window.tryAcquire("old", 1, Duration.ofSeconds(1));
        assertThat(window.size()).isEqualTo(1);

        clock.advance(Duration.ofMinutes(2));
        window.tryAcquire("new", 1, Duration.ofSeconds(1));

        assertThat(window.size()).isEqualTo(1);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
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

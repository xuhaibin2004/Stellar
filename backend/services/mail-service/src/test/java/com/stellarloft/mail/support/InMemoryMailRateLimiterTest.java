package com.stellarloft.mail.support;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryMailRateLimiterTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-25T00:00:00Z"), ZoneOffset.UTC);

    private final InMemoryMailRateLimiter limiter = new InMemoryMailRateLimiter(CLOCK);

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
                        if (limiter.tryAcquire(7L, "hourly", 5, Duration.ofHours(1))) {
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
    void multiBucketAcquireIsAllOrNothing() {
        assertThat(limiter.tryAcquire(7L, "hourly", 10, Duration.ofHours(1))).isTrue();
        assertThat(limiter.tryAcquireAll(7L, List.of(
                new MailRateLimiter.Dimension("test", 1, Duration.ofMinutes(1)),
                new MailRateLimiter.Dimension("hourly", 10, Duration.ofHours(1))
        ))).isTrue();

        assertThat(limiter.tryAcquireAll(7L, List.of(
                new MailRateLimiter.Dimension("test", 1, Duration.ofMinutes(1)),
                new MailRateLimiter.Dimension("hourly", 10, Duration.ofHours(1))
        ))).isFalse();
        // 失败的多桶占位不能污染 hourly 桶
        for (int i = 0; i < 7; i++) {
            assertThat(limiter.tryAcquire(7L, "hourly", 10, Duration.ofHours(1))).isTrue();
        }
        assertThat(limiter.tryAcquireAll(7L, List.of(
                new MailRateLimiter.Dimension("test", 1, Duration.ofMinutes(1)),
                new MailRateLimiter.Dimension("hourly", 10, Duration.ofHours(1))
        ))).isFalse();
        assertThat(limiter.tryAcquire(7L, "hourly", 10, Duration.ofHours(1))).isTrue();
        assertThat(limiter.tryAcquire(7L, "hourly", 10, Duration.ofHours(1))).isFalse();
    }
}

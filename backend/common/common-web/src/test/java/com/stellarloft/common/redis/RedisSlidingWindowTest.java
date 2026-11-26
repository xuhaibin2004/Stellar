package com.stellarloft.common.redis;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisSlidingWindowTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-11-22T06:00:00Z"), ZoneOffset.UTC);

    @Test
    @SuppressWarnings("unchecked")
    void tryAcquireAllInvokesAtomicLuaWithAllKeysAndRules() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenReturn(1L);

        RedisSlidingWindow window = new RedisSlidingWindow(redis, FIXED_CLOCK);
        boolean ok = window.tryAcquireAll(List.of(
                new RedisSlidingWindow.LimitRule("k:ip-acct", 5, Duration.ofSeconds(60)),
                new RedisSlidingWindow.LimitRule("k:acct", 15, Duration.ofMinutes(10)),
                new RedisSlidingWindow.LimitRule("k:ip", 30, Duration.ofSeconds(60))
        ), "login");

        assertThat(ok).isTrue();
        verify(redis).execute(any(RedisScript.class),
                org.mockito.ArgumentMatchers.eq(List.of(
                        "{login}k:ip-acct", "{login}k:acct", "{login}k:ip")),
                org.mockito.ArgumentMatchers.eq(String.valueOf(FIXED_CLOCK.millis())),
                any(String.class),
                org.mockito.ArgumentMatchers.eq("5"), org.mockito.ArgumentMatchers.eq("60000"),
                org.mockito.ArgumentMatchers.eq("15"), org.mockito.ArgumentMatchers.eq("600000"),
                org.mockito.ArgumentMatchers.eq("30"), org.mockito.ArgumentMatchers.eq("60000"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void tryAcquireAllShortCircuitsZeroLimitWithoutTouchingRedis() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisSlidingWindow window = new RedisSlidingWindow(redis, FIXED_CLOCK);

        boolean ok = window.tryAcquireAll(List.of(
                new RedisSlidingWindow.LimitRule("k1", 5, Duration.ofSeconds(60)),
                new RedisSlidingWindow.LimitRule("k2", 0, Duration.ofSeconds(60))
        ), "login");

        assertThat(ok).isFalse();
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void localFallbackTryAcquireAllIsStrictlyAtomicUnderConcurrency() throws InterruptedException {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new RuntimeException("redis unavailable"));

        RedisSlidingWindow window = new RedisSlidingWindow(redis, FIXED_CLOCK);
        List<RedisSlidingWindow.LimitRule> rules = List.of(
                new RedisSlidingWindow.LimitRule("k:ip-acct", 5, Duration.ofSeconds(60)),
                new RedisSlidingWindow.LimitRule("k:acct", 15, Duration.ofMinutes(10)),
                new RedisSlidingWindow.LimitRule("k:ip", 30, Duration.ofSeconds(60))
        );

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
                        if (window.tryAcquireAll(rules, "login")) {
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
        assertThat(window.count(RedisSlidingWindow.tagKey("k:acct", "login"), Duration.ofMinutes(10)))
                .isEqualTo(5L);
        assertThat(window.count(RedisSlidingWindow.tagKey("k:ip", "login"), Duration.ofSeconds(60)))
                .isEqualTo(5L);
    }

    @Test
    void tryAcquireAllRejectsMultiKeyWithoutHashTag() {
        RedisSlidingWindow window = new RedisSlidingWindow(mock(StringRedisTemplate.class), FIXED_CLOCK);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> window.tryAcquireAll(List.of(
                        new RedisSlidingWindow.LimitRule("k1", 5, Duration.ofSeconds(60)),
                        new RedisSlidingWindow.LimitRule("k2", 5, Duration.ofSeconds(60)))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tagKeyStripsBracesAndKeepsAllKeysInSameSlot() {
        assertThat(RedisSlidingWindow.tagKey("k", "{login}"))
                .isEqualTo("{login}k");
        assertThat(RedisSlidingWindow.tagKey("k", "  "))
                .isEqualTo("k");
    }
}

package com.stellarloft.identity.listener;

import com.stellarloft.identity.service.BadgeService;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class BadgeEvaluationListenerTest {

    @Test
    void coalescesBurstEventsAndRerunsWhenNewChangeArrivesMidEvaluation() throws Exception {
        BadgeService badgeService = mock(BadgeService.class);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        BadgeEvaluationListener listener = new BadgeEvaluationListener(badgeService, executor);

        AtomicInteger calls = new AtomicInteger();
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondCompleted = new CountDownLatch(2);

        doAnswer(inv -> {
            int seq = calls.incrementAndGet();
            if (seq == 1) {
                firstEntered.countDown();
                releaseFirst.await(2, TimeUnit.SECONDS);
            }
            secondCompleted.countDown();
            return null;
        }).when(badgeService).evaluate(42L);

        try {
            listener.onEvaluationRequested(new BadgeEvaluationEvent(42L));
            assertThat(firstEntered.await(2, TimeUnit.SECONDS)).isTrue();

            // 在第 1 次评估飞行途中涌入多个同用户请求，应合并成一次补跑而非丢失或 N 次全量重跑
            for (int i = 0; i < 10; i++) {
                listener.onEvaluationRequested(new BadgeEvaluationEvent(42L));
            }
            releaseFirst.countDown();

            assertThat(secondCompleted.await(2, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(50L);
            assertThat(calls.get()).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }
}

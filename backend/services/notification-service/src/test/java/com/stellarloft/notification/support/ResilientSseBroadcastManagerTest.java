package com.stellarloft.notification.support;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResilientSseBroadcastManagerTest {

    @Test
    void initializesContainerAndRetriesUntilActuallyListening() throws Exception {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        AtomicBoolean active = new AtomicBoolean(false);
        AtomicBoolean running = new AtomicBoolean(false);
        AtomicBoolean listening = new AtomicBoolean(false);
        when(container.isActive()).thenAnswer(inv -> active.get());
        when(container.isRunning()).thenAnswer(inv -> running.get());
        when(container.isListening()).thenAnswer(inv -> listening.get());
        doAnswer(inv -> {
            active.set(true);
            return null;
        }).when(container).afterPropertiesSet();
        doAnswer(inv -> {
            running.set(true);
            return null;
        }).when(container).start();
        doAnswer(inv -> {
            running.set(false);
            return null;
        }).when(container).stop();

        ResilientSseBroadcastManager manager = new ResilientSseBroadcastManager(container, 40L, 40L);
        try {
            manager.start();
            assertThat(manager.isSubscribed()).isFalse();
            verify(container).stop();

            listening.set(true);
            await().atMost(java.time.Duration.ofSeconds(2)).until(manager::isSubscribed);
            verify(container, atLeast(2)).start();
        } finally {
            manager.destroy();
        }
        verify(container).destroy();
    }

    @Test
    void healthyContainerIsNotPeriodicallyStoppedOrRestarted() throws Exception {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        AtomicBoolean running = new AtomicBoolean(false);
        when(container.isActive()).thenReturn(true);
        when(container.isRunning()).thenAnswer(inv -> running.get());
        when(container.isListening()).thenReturn(true);
        doAnswer(inv -> {
            running.set(true);
            return null;
        }).when(container).start();
        ResilientSseBroadcastManager manager = new ResilientSseBroadcastManager(container, 20L, 20L);
        try {
            manager.start();
            assertThat(manager.isSubscribed()).isTrue();
            Thread.sleep(100L);

            verify(container, times(1)).start();
            verify(container, never()).stop();
        } finally {
            manager.destroy();
        }
    }

    @Test
    void onlyNotListeningStateTriggersBoundedRecovery() throws Exception {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        AtomicBoolean running = new AtomicBoolean(false);
        AtomicBoolean listening = new AtomicBoolean(true);
        when(container.isActive()).thenReturn(true);
        when(container.isRunning()).thenAnswer(inv -> running.get());
        when(container.isListening()).thenAnswer(inv -> listening.get());
        doAnswer(inv -> {
            running.set(true);
            return null;
        }).when(container).start();
        doAnswer(inv -> {
            running.set(false);
            return null;
        }).when(container).stop();
        ResilientSseBroadcastManager manager = new ResilientSseBroadcastManager(container, 30L, 30L);
        try {
            manager.start();
            listening.set(false);
            await().atMost(java.time.Duration.ofSeconds(2)).until(() -> !manager.isSubscribed());
            await().atMost(java.time.Duration.ofSeconds(2)).untilAsserted(() -> {
                verify(container, atLeast(2)).start();
                verify(container, atLeast(1)).stop();
            });

            listening.set(true);
            await().atMost(java.time.Duration.ofSeconds(2)).until(manager::isSubscribed);
        } finally {
            manager.destroy();
        }
    }
}

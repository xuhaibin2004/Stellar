package com.stellarloft.common.lexicon;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 弹性订阅管理器用例（对照 notification 的 {@code ResilientSseBroadcastManagerTest}）。
 *
 * <p>比 SSE 版本多守两条本模块特有的纪律：无 Supplier 时连容器都不启动；
 * 只有「曾经失败过」的恢复才补拉，首次顺利订阅不补。
 */
class ResilientSensitiveWordSyncManagerTest {

    @Test
    @DisplayName("没有拉取实现时连订阅容器都不启动：不占 Redis 连接")
    void withoutSupplierContainerIsNeverStarted() throws Exception {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        SensitiveWordSyncCoordinator coordinator = mock(SensitiveWordSyncCoordinator.class);
        when(coordinator.hasSupplier()).thenReturn(false);
        ResilientSensitiveWordSyncManager manager =
                new ResilientSensitiveWordSyncManager(container, coordinator, 30L, 30L);
        try {
            manager.start();
            Thread.sleep(120L);

            assertThat(manager.isSubscribed()).isFalse();
            verify(container, never()).afterPropertiesSet();
            verify(container, never()).start();
            verify(coordinator, never()).syncAsync(anyString());
        } finally {
            manager.destroy();
        }
    }

    @Test
    @DisplayName("Redis 启动不可用：不阻塞启动，后台重试直到真的在监听，并在恢复时补拉一次")
    void retriesUntilListeningThenCatchesUp() throws Exception {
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
        SensitiveWordSyncCoordinator coordinator = mock(SensitiveWordSyncCoordinator.class);
        when(coordinator.hasSupplier()).thenReturn(true);

        ResilientSensitiveWordSyncManager manager =
                new ResilientSensitiveWordSyncManager(container, coordinator, 40L, 40L);
        try {
            manager.start();
            assertThat(manager.isSubscribed()).isFalse();
            verify(container).stop();
            verify(coordinator, never()).syncAsync(anyString());

            listening.set(true);
            await().atMost(Duration.ofSeconds(2)).until(manager::isSubscribed);
            verify(container, atLeast(2)).start();
            verify(coordinator, times(1))
                    .syncAsync(SensitiveWordSyncMetrics.TRIGGER_REDIS_RECONNECTED);
        } finally {
            manager.destroy();
        }
        verify(container).destroy();
    }

    @Test
    @DisplayName("首次就订阅成功时不补拉：启动首拉马上会跑，不必重复")
    void firstHealthySubscriptionDoesNotCatchUp() throws Exception {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        AtomicBoolean running = new AtomicBoolean(false);
        when(container.isActive()).thenReturn(true);
        when(container.isRunning()).thenAnswer(inv -> running.get());
        when(container.isListening()).thenReturn(true);
        doAnswer(inv -> {
            running.set(true);
            return null;
        }).when(container).start();
        SensitiveWordSyncCoordinator coordinator = mock(SensitiveWordSyncCoordinator.class);
        when(coordinator.hasSupplier()).thenReturn(true);

        ResilientSensitiveWordSyncManager manager =
                new ResilientSensitiveWordSyncManager(container, coordinator, 20L, 20L);
        try {
            manager.start();
            assertThat(manager.isSubscribed()).isTrue();
            Thread.sleep(100L);

            verify(container, times(1)).start();
            verify(container, never()).stop();
            verify(coordinator, never()).syncAsync(anyString());
        } finally {
            manager.destroy();
        }
    }

    @Test
    @DisplayName("健康容器不被反复 stop/start")
    void healthyContainerIsNotPeriodicallyRestarted() throws Exception {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        AtomicBoolean running = new AtomicBoolean(false);
        when(container.isActive()).thenReturn(true);
        when(container.isRunning()).thenAnswer(inv -> running.get());
        when(container.isListening()).thenReturn(true);
        doAnswer(inv -> {
            running.set(true);
            return null;
        }).when(container).start();
        SensitiveWordSyncCoordinator coordinator = mock(SensitiveWordSyncCoordinator.class);
        when(coordinator.hasSupplier()).thenReturn(true);

        ResilientSensitiveWordSyncManager manager =
                new ResilientSensitiveWordSyncManager(container, coordinator, 20L, 20L);
        try {
            manager.start();
            Thread.sleep(150L);

            verify(container, times(1)).start();
            verify(container, never()).stop();
        } finally {
            manager.destroy();
        }
    }

    @Test
    @DisplayName("订阅掉线后由健康巡检发现，恢复时同样补拉一次")
    void healthCheckRecoveryCatchesUp() throws Exception {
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
        SensitiveWordSyncCoordinator coordinator = mock(SensitiveWordSyncCoordinator.class);
        when(coordinator.hasSupplier()).thenReturn(true);

        ResilientSensitiveWordSyncManager manager =
                new ResilientSensitiveWordSyncManager(container, coordinator, 30L, 30L);
        try {
            manager.start();
            assertThat(manager.isSubscribed()).isTrue();
            verify(coordinator, never()).syncAsync(anyString());

            listening.set(false);
            await().atMost(Duration.ofSeconds(2)).until(() -> !manager.isSubscribed());
            Thread.sleep(80L);

            listening.set(true);
            await().atMost(Duration.ofSeconds(2)).until(manager::isSubscribed);
            await().atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                    verify(coordinator, times(1))
                            .syncAsync(SensitiveWordSyncMetrics.TRIGGER_REDIS_RECONNECTED));
        } finally {
            manager.destroy();
        }
    }
}

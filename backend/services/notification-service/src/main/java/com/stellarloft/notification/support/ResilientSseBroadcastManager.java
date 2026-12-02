package com.stellarloft.notification.support;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** 弹性托管 Redis 订阅容器：启动失败后台重试，成功后只做低频健康巡检。 */
@Slf4j
public class ResilientSseBroadcastManager implements SmartLifecycle, DisposableBean {

    public static final long RETRY_INTERVAL_MILLIS = 30_000L;
    static final long HEALTH_CHECK_INTERVAL_MILLIS = 60_000L;
    private static final int RECONNECT_FAILURE_THRESHOLD = 2;

    private final RedisMessageListenerContainer delegate;
    private final long retryIntervalMillis;
    private final long healthCheckIntervalMillis;
    private final Object lifecycleMonitor = new Object();
    private final ScheduledExecutorService retryExecutor =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "sse-broadcast-retry");
                thread.setDaemon(true);
                return thread;
            });

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean subscribed = new AtomicBoolean(false);
    private final AtomicLong lastWarnAt = new AtomicLong(0L);
    private final AtomicLong notListeningRetries = new AtomicLong();
    private ScheduledFuture<?> retryTask;
    private ScheduledFuture<?> healthTask;

    public ResilientSseBroadcastManager(RedisMessageListenerContainer delegate) {
        this(delegate, RETRY_INTERVAL_MILLIS, HEALTH_CHECK_INTERVAL_MILLIS);
    }

    ResilientSseBroadcastManager(RedisMessageListenerContainer delegate, long retryIntervalMillis) {
        this(delegate, retryIntervalMillis, HEALTH_CHECK_INTERVAL_MILLIS);
    }

    public ResilientSseBroadcastManager(RedisMessageListenerContainer delegate, long retryIntervalMillis,
                                        long healthCheckIntervalMillis) {
        this.delegate = delegate;
        this.retryIntervalMillis = Math.max(10L, retryIntervalMillis);
        this.healthCheckIntervalMillis = Math.max(10L, healthCheckIntervalMillis);
    }

    @Override
    public void start() {
        running.set(true);
        trySubscribe();
    }

    @Override
    public void stop() {
        running.set(false);
        synchronized (lifecycleMonitor) {
            cancelRetry();
            cancelHealthCheck();
            stopDelegateQuietly();
            subscribed.set(false);
        }
    }

    @Override
    public void destroy() {
        stop();
        retryExecutor.shutdownNow();
        synchronized (lifecycleMonitor) {
            try {
                delegate.destroy();
            } catch (Exception e) {
                log.debug("SSE 订阅容器销毁失败（忽略）: {}", e.getMessage());
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    public boolean isSubscribed() {
        return subscribed.get() && delegate.isRunning() && delegate.isListening();
    }

    private void trySubscribe() {
        synchronized (lifecycleMonitor) {
            if (!running.get() || (subscribed.get() && delegate.isListening())) {
                return;
            }
            try {
                boolean staleListener = delegate.isRunning() && !delegate.isListening();
                if (staleListener && notListeningRetries.incrementAndGet() >= RECONNECT_FAILURE_THRESHOLD) {
                    stopDelegateQuietly();
                    notListeningRetries.set(0L);
                }
                if (!delegate.isActive()) {
                    delegate.afterPropertiesSet();
                }
                boolean startedNow = !delegate.isRunning();
                if (startedNow) {
                    delegate.start();
                }
                if (!delegate.isRunning() || !delegate.isListening()) {
                    subscribed.set(false);
                    if (startedNow) {
                        stopDelegateQuietly();
                    }
                    warnThrottled("isRunning=" + delegate.isRunning() + ", isListening=" + delegate.isListening());
                    scheduleRetryIfAbsent();
                    return;
                }
                boolean firstSuccess = subscribed.compareAndSet(false, true);
                notListeningRetries.set(0L);
                cancelRetry();
                scheduleHealthCheckIfAbsent();
                if (firstSuccess) {
                    log.info("SSE 广播订阅已建立（channel={}）", RedisSsePushPublisher.CHANNEL);
                }
            } catch (RuntimeException e) {
                subscribed.set(false);
                stopDelegateQuietly();
                warnThrottled(e.getMessage());
                scheduleRetryIfAbsent();
            }
        }
    }

    private void inspectHealth() {
        synchronized (lifecycleMonitor) {
            if (!running.get()) {
                return;
            }
            if (delegate.isRunning() && delegate.isListening()) {
                if (subscribed.compareAndSet(false, true)) {
                    cancelRetry();
                    log.info("Redis SSE 订阅已恢复（channel={}）", RedisSsePushPublisher.CHANNEL);
                }
                return;
            }
            subscribed.set(false);
            warnThrottled("isRunning=" + delegate.isRunning() + ", isListening=" + delegate.isListening());
            scheduleRetryIfAbsent();
        }
    }

    private void stopDelegateQuietly() {
        try {
            delegate.stop();
        } catch (RuntimeException e) {
            log.debug("SSE 订阅容器停止失败（忽略）: {}", e.getMessage());
        }
    }

    private synchronized void scheduleRetryIfAbsent() {
        if (!running.get() || retryExecutor.isShutdown() || (retryTask != null && !retryTask.isDone())) {
            return;
        }
        retryTask = retryExecutor.scheduleWithFixedDelay(this::trySubscribe,
                retryIntervalMillis, retryIntervalMillis, TimeUnit.MILLISECONDS);
    }

    private synchronized void scheduleHealthCheckIfAbsent() {
        if (!running.get() || retryExecutor.isShutdown() || (healthTask != null && !healthTask.isDone())) {
            return;
        }
        healthTask = retryExecutor.scheduleWithFixedDelay(this::inspectHealth,
                healthCheckIntervalMillis, healthCheckIntervalMillis, TimeUnit.MILLISECONDS);
    }

    private synchronized void cancelRetry() {
        if (retryTask != null) {
            retryTask.cancel(false);
            retryTask = null;
        }
    }

    private synchronized void cancelHealthCheck() {
        if (healthTask != null) {
            healthTask.cancel(false);
            healthTask = null;
        }
    }

    private void warnThrottled(String detail) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last >= retryIntervalMillis && lastWarnAt.compareAndSet(last, now)) {
            log.warn("Redis SSE 订阅未就绪，服务继续启动并在后台有界重试: {}", detail);
        }
    }
}

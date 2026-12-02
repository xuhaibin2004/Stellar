package com.stellarloft.common.lexicon;

import com.stellarloft.moderation.api.SensitiveWordConstants;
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

/**
 * 弹性托管 Redis 订阅容器：启动失败后台重试，成功后只做低频健康巡检。
 *
 * <p>与 notification 的 {@code ResilientSseBroadcastManager} 同款实现，本类多两件事：
 * <ol>
 *   <li>{@link #start()} 先问协调器「有没有拉取实现」。没有就直接返回，连
 *       {@code afterPropertiesSet()} 都不调——mail-service 这类不参与词库的服务不会因此多出
 *       一条 Redis 订阅连接。</li>
 *   <li>订阅从「失败」恢复到「成功」时，主动补一轮同步。断连窗口里错过的广播已经丢了，
 *       不补就会一直陈旧到下一个 30s 对账周期。</li>
 * </ol>
 *
 * <p><b>为什么容器由本类局部持有而不是注册成 Bean</b>：{@code RedisMessageListenerContainer}
 * 是个「共享型」基础设施对象，一旦作为 Bean 暴露，notification 的 {@code ssePushListenerContainer}
 * 或将来任何一个监听器都可能被注入到别人的容器里，造成订阅串台。这里 {@code new} 出来自己管，
 * 生命周期完全可控。
 */
@Slf4j
public class ResilientSensitiveWordSyncManager implements SmartLifecycle, DisposableBean {

    static final long RETRY_INTERVAL_MILLIS = 30_000L;
    static final long HEALTH_CHECK_INTERVAL_MILLIS = 300_000L;

    private final RedisMessageListenerContainer delegate;
    private final SensitiveWordSyncCoordinator coordinator;
    private final long retryIntervalMillis;
    private final long healthCheckIntervalMillis;
    private final Object lifecycleMonitor = new Object();
    private final ScheduledExecutorService retryExecutor =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "sensitive-word-sync-retry");
                thread.setDaemon(true);
                return thread;
            });

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean subscribed = new AtomicBoolean(false);
    /** 是否经历过「订阅不可用」：恢复时据此决定要不要补一轮同步（首次顺利订阅则不必） */
    private final AtomicBoolean failedOnce = new AtomicBoolean(false);
    private final AtomicLong lastWarnAt = new AtomicLong(0L);
    private ScheduledFuture<?> retryTask;
    private ScheduledFuture<?> healthTask;

    public ResilientSensitiveWordSyncManager(RedisMessageListenerContainer delegate,
                                             SensitiveWordSyncCoordinator coordinator) {
        this(delegate, coordinator, RETRY_INTERVAL_MILLIS, HEALTH_CHECK_INTERVAL_MILLIS);
    }

    ResilientSensitiveWordSyncManager(RedisMessageListenerContainer delegate,
                                      SensitiveWordSyncCoordinator coordinator,
                                      long retryIntervalMillis) {
        this(delegate, coordinator, retryIntervalMillis, HEALTH_CHECK_INTERVAL_MILLIS);
    }

    ResilientSensitiveWordSyncManager(RedisMessageListenerContainer delegate,
                                      SensitiveWordSyncCoordinator coordinator,
                                      long retryIntervalMillis,
                                      long healthCheckIntervalMillis) {
        this.delegate = delegate;
        this.coordinator = coordinator;
        this.retryIntervalMillis = Math.max(10L, retryIntervalMillis);
        this.healthCheckIntervalMillis = Math.max(10L, healthCheckIntervalMillis);
    }

    @Override
    public void start() {
        running.set(true);
        if (coordinator == null || !coordinator.hasSupplier()) {
            // 没有拉取实现：连订阅都不建立，避免无意义地占用一条 Redis 连接
            log.debug("未注册 SensitiveWordSnapshotSupplier，跳过词库广播订阅");
            return;
        }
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
                log.debug("词库订阅容器销毁失败（忽略）: {}", e.getMessage());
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
                if (!delegate.isActive()) {
                    delegate.afterPropertiesSet();
                }
                boolean startedNow = !delegate.isRunning();
                if (startedNow) {
                    delegate.start();
                }
                if (!delegate.isRunning() || !delegate.isListening()) {
                    subscribed.set(false);
                    failedOnce.set(true);
                    if (startedNow) {
                        stopDelegateQuietly();
                    }
                    warnThrottled("isRunning=" + delegate.isRunning() + ", isListening=" + delegate.isListening());
                    scheduleRetryIfAbsent();
                    return;
                }
                boolean firstSuccess = subscribed.compareAndSet(false, true);
                cancelRetry();
                scheduleHealthCheckIfAbsent();
                if (firstSuccess) {
                    log.info("敏感词词库广播订阅已建立（channel={}）",
                            SensitiveWordConstants.REDIS_SYNC_CHANNEL);
                    catchUpAfterOutage();
                }
            } catch (RuntimeException e) {
                subscribed.set(false);
                failedOnce.set(true);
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
                    log.info("敏感词词库广播订阅已恢复（channel={}）",
                            SensitiveWordConstants.REDIS_SYNC_CHANNEL);
                    catchUpAfterOutage();
                }
                return;
            }
            subscribed.set(false);
            failedOnce.set(true);
            warnThrottled("isRunning=" + delegate.isRunning() + ", isListening=" + delegate.isListening());
            scheduleRetryIfAbsent();
        }
    }

    /**
     * 断连恢复后补一轮同步。
     *
     * <p>只在「此前确实失败过」时触发：首次顺利订阅说明启动首拉马上就会跑，不必重复。
     * 标志用 {@code compareAndSet} 消费，保证一次故障只补一轮。
     */
    private void catchUpAfterOutage() {
        if (coordinator == null || !failedOnce.compareAndSet(true, false)) {
            return;
        }
        log.info("词库订阅已恢复，立即补拉一次快照以追平断连期间错过的变更");
        coordinator.syncAsync(SensitiveWordSyncMetrics.TRIGGER_REDIS_RECONNECTED);
    }

    private void stopDelegateQuietly() {
        try {
            delegate.stop();
        } catch (RuntimeException e) {
            log.debug("词库订阅容器停止失败（忽略）: {}", e.getMessage());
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
            log.warn("Redis 词库订阅未就绪，服务继续启动并在后台有界重试: {}", detail);
        }
    }
}

package com.stellarloft.common.lexicon;

import com.stellarloft.common.sensitive.MatchMode;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.common.sensitive.SensitiveWordRule;
import com.stellarloft.moderation.api.SensitiveWordEntry;
import com.stellarloft.moderation.api.SensitiveWordSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 动态词库同步中枢：把「谁去拉、什么时候拉、拉回来怎么合并」收敛到一处。
 *
 * <p><b>四个触发源</b>（对应 {@link SensitiveWordSyncMetrics} 的 {@code trigger} 标签）：
 * <ol>
 *   <li>{@code startup}：{@link ApplicationReadyEvent} 后的异步首拉，失败按 2s / 5s / 10s 退避；
 *       绝不阻塞 Spring Boot 启动线程，也绝不 fail-fast（治理服务可能比本服务起得晚）。</li>
 *   <li>{@code pubsub}：收到 Redis 广播，带 {@code [0, maxJitterMs]} 随机抖动，防 10+ 实例同时回源。</li>
 *   <li>{@code poll}：{@code @Scheduled} 周期版本对账，是 Redis 丢包 / 停服时的最终一致兜底。</li>
 *   <li>{@code local} / {@code manual}：治理服务写完词库后的本机即时重载、管理员手动重载。</li>
 * </ol>
 *
 * <p><b>Single-Flight（这是本类存在的核心理由）</b>：无论同一时刻涌进多少次广播或定时唤醒，
 * 同一实例<b>最多只有 1 个在飞 RPC</b>；在飞期间到达的信号不排队、不重复拉，只让「排队标志」
 * 再置一次——于是 N 个并发信号最多产生 <b>2 次</b> RPC（一次立即、一次追平），而不是 N 次。
 * 第二个 RPC 是必需的：信号 v12 可能在服务端尚未提交 v12 时就已到达，此时第一次拉取只能拿到
 * v11，必须再追一轮才能收敛。
 *
 * <p><b>线程纪律</b>：所有网络 I/O 都在本类自持的单线程守护执行器上跑（{@code sensitive-lexicon-sync}），
 * 请求线程与启动线程都不碰。{@link #destroy()} 里 {@code shutdownNow()}，避免测试上下文反复创建
 * 造成线程泄漏。
 *
 * <p><b>无 Supplier 时全程惰性</b>：{@link #hasSupplier()} 用 {@link ObjectProvider} 运行时解析，
 * 为空时首拉 / 对账 / 信号 / 订阅全部直接返回——不建线程任务、不建 Redis 连接、不发 RPC。
 * 这正是「5 个服务的现有行为零变化」的技术保证。
 */
@Slf4j
public class SensitiveWordSyncCoordinator implements DisposableBean {

    /** 启动首拉失败后的退避梯度（毫秒） */
    static final long[] DEFAULT_STARTUP_RETRY_DELAYS_MS = {2_000L, 5_000L, 10_000L};

    /** 同一条失败 WARN 的最小间隔 */
    private static final long WARN_INTERVAL_MILLIS = 60_000L;

    private final SensitiveWordMatcher matcher;
    private final ObjectProvider<SensitiveWordSnapshotSupplier> supplierProvider;
    private final SensitiveLexiconProperties properties;
    private final long[] startupRetryDelaysMs;
    private final ScheduledExecutorService executor;

    /** 实际执行拉取的互斥闸门：保证同一时刻只有 1 个在飞 RPC */
    private final AtomicBoolean syncing = new AtomicBoolean(false);

    /**
     * 「已有排队任务」标志：在飞/排队期间到达的信号不再重复提交任务，只让在飞的那次追平。
     *
     * <p>没有它的话，20 条并发广播会排成 20 个任务依次执行，等于 20 次 RPC——
     * 单线程执行器并不能自动去重，必须显式合并。
     */
    private final AtomicBoolean syncQueued = new AtomicBoolean(false);

    /** 当前待执行任务的触发源标签（后到覆盖先到，只影响指标标签） */
    private final AtomicReference<String> pendingTrigger = new AtomicReference<>(SensitiveWordSyncMetrics.TRIGGER_POLL);

    /** 是否已成功拉取过至少一次（启动退避重试据此提前收工） */
    private volatile boolean loadedOnce = false;

    /** 管理员强制刷新标记：下一次拉取用 {@code afterVersion = -1} 要全量 */
    private final AtomicBoolean forceRequested = new AtomicBoolean(false);

    private final AtomicLong lastWarnAt = new AtomicLong(0L);

    public SensitiveWordSyncCoordinator(SensitiveWordMatcher matcher,
                                        ObjectProvider<SensitiveWordSnapshotSupplier> supplierProvider,
                                        SensitiveLexiconProperties properties) {
        this(matcher, supplierProvider, properties, DEFAULT_STARTUP_RETRY_DELAYS_MS, defaultExecutor());
    }

    /** 测试用：可注入退避梯度与执行器 */
    SensitiveWordSyncCoordinator(SensitiveWordMatcher matcher,
                                 ObjectProvider<SensitiveWordSnapshotSupplier> supplierProvider,
                                 SensitiveLexiconProperties properties,
                                 long[] startupRetryDelaysMs,
                                 ScheduledExecutorService executor) {
        this.matcher = matcher;
        this.supplierProvider = supplierProvider;
        this.properties = properties;
        this.startupRetryDelaysMs = startupRetryDelaysMs == null ? new long[0] : startupRetryDelaysMs.clone();
        this.executor = executor;
        SensitiveWordSyncMetrics.registerGauges(matcher);
    }

    private static ScheduledExecutorService defaultExecutor() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "sensitive-lexicon-sync");
            thread.setDaemon(true);
            return thread;
        });
    }

    // ===== 触发源 =====

    /** 启动首拉 + 有界退避重试（异步，绝不阻塞启动线程） */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!hasSupplier()) {
            log.debug("未注册 SensitiveWordSnapshotSupplier，动态词库同步不启用（静态基线继续生效）");
            return;
        }
        scheduleSync(SensitiveWordSyncMetrics.TRIGGER_STARTUP, 0L);
        if (properties.isStartupRetries()) {
            scheduleStartupRetry(0);
        }
    }

    /** 周期版本对账：Redis 丢包 / 停服时的最终一致兜底 */
    @Scheduled(fixedDelayString = "${stellar.moderation.sensitive-lexicon.sync-interval-ms:30000}",
            initialDelayString = "${stellar.moderation.sensitive-lexicon.sync-initial-delay-ms:15000}")
    public void poll() {
        if (!properties.isSyncEnabled() || !hasSupplier()) {
            return;
        }
        scheduleSync(SensitiveWordSyncMetrics.TRIGGER_POLL, 0L);
    }

    /**
     * 收到广播信号：版本不比本地新就直接忽略（迟到帧、重复帧），否则带抖动调度一次拉取。
     *
     * @param version 广播里的版本号
     * @param reason  变更原因（仅日志/标签用，不放词条）
     */
    public void onSignal(long version, String reason) {
        if (!hasSupplier()) {
            return;
        }
        if (version <= matcher.dynamicVersion()) {
            log.debug("忽略过期的词库广播: signalVersion={}, localVersion={}", version, matcher.dynamicVersion());
            return;
        }
        scheduleSync(SensitiveWordSyncMetrics.TRIGGER_PUBSUB, jitterMillis());
    }

    /**
     * 异步触发一次拉取（不抖动、不阻塞调用线程）。
     *
     * <p>用于「Redis 订阅恢复」这类<b>必须立刻追平</b>的场景：断连窗口里错过的广播已经丢了，
     * 再叠一层抖动只是白白延长陈旧时间。
     */
    public void syncAsync(String trigger) {
        if (!hasSupplier()) {
            return;
        }
        scheduleSync(trigger, 0L);
    }

    /**
     * 同步拉取一次（阻塞调用线程直到完成或发现已有在飞任务）。
     *
     * <p>留给「治理服务本机写完词库」与测试使用。若已有在飞任务，本次直接返回 {@code false}——
     * 那个在飞任务会把版本追平，没必要再打一次。
     *
     * @return 内核是否真的被替换
     */
    public boolean syncNow(String trigger) {
        return runSyncAndWait(() -> doSync(trigger) == SyncOutcome.UPDATED);
    }

    /**
     * 管理员手动重载：以 {@code afterVersion = -1} 强制要全量快照（版本号没变也重建自动机）。
     *
     * @return 内核是否真的被替换
     */
    public boolean forceSync() {
        if (!hasSupplier()) {
            return false;
        }
        return runSyncAndWait(() -> {
            forceRequested.set(true);
            return doSync(SensitiveWordSyncMetrics.TRIGGER_MANUAL) == SyncOutcome.UPDATED;
        });
    }

    private boolean runSyncAndWait(java.util.concurrent.Callable<Boolean> sync) {
        try {
            Future<Boolean> result = executor.submit(sync);
            return result.get(130, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException | RejectedExecutionException e) {
            warnThrottled("同步等待失败: " + e);
            return false;
        }
    }

    /**
     * 直接应用一份快照（治理服务写事务提交后本机自用，不等 Redis 回环）。
     *
     * @return 内核是否真的被替换
     */
    public boolean applySnapshot(SensitiveWordSnapshot snapshot) {
        return applySnapshot(snapshot, SensitiveWordSyncMetrics.TRIGGER_LOCAL);
    }

    // ===== 查询 =====

    /** 是否注册了拉取实现；为空时本协调器全程惰性 */
    public boolean hasSupplier() {
        return supplierProvider.getIfAvailable() != null;
    }

    /** 是否有在飞或已排队的同步任务（观测/测试用） */
    public boolean isBusy() {
        return syncing.get() || syncQueued.get();
    }

    // ===== 内部：调度 =====

    private void scheduleSync(String trigger, long delayMs) {
        pendingTrigger.set(trigger);
        if (!syncQueued.compareAndSet(false, true)) {
            // 已有任务在排队或执行：它会把最新版本追平，这里不再重复提交
            return;
        }
        try {
            executor.schedule(this::runQueuedSync, Math.max(0L, delayMs), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            syncQueued.set(false);
            log.debug("词库同步执行器已关闭，忽略本次调度: trigger={}", trigger);
        }
    }

    private void runQueuedSync() {
        // 先放开排队标志：执行期间到达的新信号可以再排一轮（最多再 1 次 RPC）
        syncQueued.set(false);
        String trigger = pendingTrigger.get();
        try {
            doSync(trigger);
        } catch (RuntimeException e) {
            // doSync 内部已兜住 Supplier 异常；这里防的是「我们自己的 bug」打挂调度线程
            warnThrottled("词库同步任务异常: " + e);
            SensitiveWordSyncMetrics.recordSync(trigger, SensitiveWordSyncMetrics.RESULT_FAILED);
        }
    }

    private void scheduleStartupRetry(int index) {
        if (index >= startupRetryDelaysMs.length) {
            return;
        }
        long delay = Math.max(0L, startupRetryDelaysMs[index]);
        try {
            executor.schedule(() -> {
                if (loadedOnce) {
                    return;
                }
                if (doSync(SensitiveWordSyncMetrics.TRIGGER_STARTUP) == SyncOutcome.FAILED) {
                    scheduleStartupRetry(index + 1);
                }
            }, delay, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            log.debug("词库同步执行器已关闭，放弃启动退避重试");
        }
    }

    private long jitterMillis() {
        long max = properties.getMaxJitterMs();
        if (max <= 0L) {
            return 0L;
        }
        return ThreadLocalRandom.current().nextLong(max + 1L);
    }

    // ===== 内部：一次拉取 =====

    private SyncOutcome doSync(String trigger) {
        SensitiveWordSnapshotSupplier supplier = supplierProvider.getIfAvailable();
        if (supplier == null) {
            return SyncOutcome.UNCHANGED;
        }
        if (!syncing.compareAndSet(false, true)) {
            return SyncOutcome.UNCHANGED;
        }
        try {
            long afterVersion = forceRequested.getAndSet(false) ? -1L : matcher.dynamicVersion();
            return fetchOnce(supplier, trigger, afterVersion);
        } finally {
            syncing.set(false);
        }
    }

    private SyncOutcome fetchOnce(SensitiveWordSnapshotSupplier supplier, String trigger, long afterVersion) {
        Optional<SensitiveWordSnapshot> fetched;
        try {
            fetched = supplier.fetchIfUpdated(afterVersion);
        } catch (RuntimeException e) {
            // 治理服务不可达 / 表未建 / 超时：保留内存里的旧词库继续拦截，只记一次限频 WARN
            warnThrottled("词库拉取失败，继续使用当前内存词库（静态基线 + 上次成功快照）: " + e);
            SensitiveWordSyncMetrics.recordSync(trigger, SensitiveWordSyncMetrics.RESULT_FAILED);
            return SyncOutcome.FAILED;
        }
        loadedOnce = true;
        if (fetched == null || fetched.isEmpty()) {
            SensitiveWordSyncMetrics.recordSync(trigger, SensitiveWordSyncMetrics.RESULT_UNCHANGED);
            return SyncOutcome.UNCHANGED;
        }
        return applySnapshot(fetched.get(), trigger) ? SyncOutcome.UPDATED : SyncOutcome.UNCHANGED;
    }

    private boolean applySnapshot(SensitiveWordSnapshot snapshot, String trigger) {
        if (snapshot == null || !snapshot.changed()) {
            SensitiveWordSyncMetrics.recordSync(trigger, SensitiveWordSyncMetrics.RESULT_UNCHANGED);
            return false;
        }
        long version = snapshot.version();
        long localVersion = matcher.dynamicVersion();
        if (version < localVersion) {
            // 乱序 / 慢节点回放：绝不让词库版本回退
            log.debug("丢弃更旧的词库快照: snapshotVersion={}, localVersion={}", version, localVersion);
            SensitiveWordSyncMetrics.recordSync(trigger, SensitiveWordSyncMetrics.RESULT_UNCHANGED);
            return false;
        }
        // 同版本但服务端显式说 changed=true：强制重编译。
        // 引导期必须这条——t_sensitive_word_meta 缺行时治理侧版本恒为 0，本地也是 0，
        // 若按「同版本跳过」处理，首次全量永远装不进内核。
        boolean force = version == localVersion;
        List<SensitiveWordRule> rules = toRules(snapshot.words());
        boolean updated = matcher.updateDynamicRules(rules, version, force);
        SensitiveWordSyncMetrics.recordSync(trigger,
                updated ? SensitiveWordSyncMetrics.RESULT_UPDATED : SensitiveWordSyncMetrics.RESULT_UNCHANGED);
        if (updated) {
            // 只打数量与版本号，绝不打词条
            log.info("敏感词动态词库已热更新: version={}, count={}, trigger={}",
                    version, rules.size(), trigger);
        }
        return updated;
    }

    /**
     * 契约 DTO → 内核规则。
     *
     * <p>逐条 try/catch：一条脏数据（归一化后为空、超长、字段为 null）不该让整轮同步失败——
     * 否则一个坏词条会让全站词库永远停在旧版本。跳过的条目只计数，不打内容。
     */
    private static List<SensitiveWordRule> toRules(List<SensitiveWordEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<SensitiveWordRule> rules = new ArrayList<>(entries.size());
        int skipped = 0;
        for (SensitiveWordEntry entry : entries) {
            if (entry == null) {
                skipped++;
                continue;
            }
            try {
                rules.add(new SensitiveWordRule(entry.normalizedWord(), MatchMode.fromCode(entry.matchMode())));
            } catch (RuntimeException e) {
                skipped++;
            }
        }
        if (skipped > 0) {
            log.warn("词库快照中有 {} 条词条无法解析，已跳过（其余 {} 条正常装载）", skipped, rules.size());
        }
        return List.copyOf(rules);
    }

    private void warnThrottled(String detail) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarnAt.compareAndSet(last, now)) {
            log.warn("{}", detail);
        }
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }

    /** 一次拉取的结果：启动退避重试只对 {@link #FAILED} 继续重试 */
    private enum SyncOutcome {
        UPDATED,
        UNCHANGED,
        FAILED
    }
}

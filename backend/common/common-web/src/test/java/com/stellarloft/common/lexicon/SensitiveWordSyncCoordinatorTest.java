package com.stellarloft.common.lexicon;

import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.moderation.api.SensitiveWordConstants;
import com.stellarloft.moderation.api.SensitiveWordEntry;
import com.stellarloft.moderation.api.SensitiveWordSnapshot;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 协调器行为用例：拉取语义、版本单调、Single-Flight 合并、失败降级。
 *
 * <p>全部用真实执行器 + Awaitility 等待结果，不用「同线程执行器」把异步掩盖掉——
 * 这些用例的价值恰恰在于「异步路径真的会把版本装进去」。
 */
class SensitiveWordSyncCoordinatorTest {

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    private SimpleMeterRegistry registry;
    private SensitiveWordSyncCoordinator coordinator;

    @BeforeEach
    void setUpRegistry() {
        // 全局 CompositeMeterRegistry 在没有任何子注册表时 count() 恒为 0，
        // 必须先挂一个真实注册表才能断言指标增量（与 BlockMetricsTest 同款做法）
        registry = new SimpleMeterRegistry();
        Metrics.addRegistry(registry);
    }

    @AfterEach
    void tearDown() {
        if (coordinator != null) {
            coordinator.destroy();
        }
        executor.shutdownNow();
        Metrics.removeRegistry(registry);
        registry.close();
    }

    // ===== 基本拉取 =====

    @Test
    @DisplayName("启动首拉：拿到快照后词条立即生效，静态基线不受影响")
    void startupFetchAppliesSnapshot() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("静态词");
        coordinator = coordinator(matcher, supplierReturning(snapshot(5, true, "动态词")));

        coordinator.onApplicationReady();

        await().atMost(Duration.ofSeconds(3)).until(() -> matcher.dynamicVersion() == 5L);
        assertThat(matcher.contains("这里有动态词")).isTrue();
        assertThat(matcher.contains("这里有静态词")).isTrue();
        assertThat(matcher.dynamicWordCount()).isEqualTo(1);
        assertThat(matcher.staticWordCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("changed=false 的快照不碰内核：版本与编译时间都不变")
    void unchangedSnapshotDoesNotTouchKernel() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        AtomicInteger calls = new AtomicInteger();
        coordinator = coordinator(matcher, currentVersion -> {
            calls.incrementAndGet();
            return Optional.of(SensitiveWordSnapshot.unchanged(7, LocalDateTime.now()));
        });

        assertThat(coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL)).isFalse();

        assertThat(calls).hasValue(1);
        assertThat(matcher.dynamicVersion()).isZero();
        assertThat(matcher.effectiveWordCount()).isZero();
    }

    @Test
    @DisplayName("Supplier 返回 Optional.empty() 等价于「本轮不动」")
    void emptyOptionalIsUnchanged() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("广告");
        coordinator = coordinator(matcher, currentVersion -> Optional.empty());

        assertThat(coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL)).isFalse();
        assertThat(matcher.contains("广告")).isTrue();
    }

    // ===== 版本单调与全量替换 =====

    @Test
    @DisplayName("迟到的旧版本不覆盖新版本：v9 不会把 v10 顶掉")
    void olderVersionIsDiscarded() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        AtomicReference<SensitiveWordSnapshot> next = new AtomicReference<>(snapshot(10, true, "新词"));
        coordinator = coordinator(matcher, currentVersion -> Optional.of(next.get()));

        assertThat(coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL)).isTrue();
        assertThat(matcher.dynamicVersion()).isEqualTo(10L);

        next.set(snapshot(9, true, "旧词"));
        assertThat(coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL)).isFalse();

        assertThat(matcher.dynamicVersion()).isEqualTo(10L);
        assertThat(matcher.contains("新词")).isTrue();
        assertThat(matcher.contains("旧词")).isFalse();
    }

    @Test
    @DisplayName("全量替换语义：新快照里没有的词立即失效（停用/删除靠这个生效）")
    void fullReplacementDropsMissingWords() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        AtomicReference<SensitiveWordSnapshot> next =
                new AtomicReference<>(snapshot(1, true, "甲词", "乙词"));
        coordinator = coordinator(matcher, currentVersion -> Optional.of(next.get()));

        coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL);
        assertThat(matcher.contains("甲词")).isTrue();
        assertThat(matcher.contains("乙词")).isTrue();

        next.set(snapshot(2, true, "乙词"));
        coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL);

        assertThat(matcher.contains("甲词")).isFalse();
        assertThat(matcher.contains("乙词")).isTrue();
        assertThat(matcher.dynamicWordCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("同版本但 changed=true 时强制重编译：引导期版本恒为 0 也能把首份词表装进去")
    void sameVersionForceRebuilds() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        // 版本 0 == 本地 0，且 t_sensitive_word_meta 缺行时治理侧版本也恒为 0
        coordinator = coordinator(matcher, supplierReturning(snapshot(0, true, "引导词")));

        assertThat(coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_STARTUP)).isTrue();

        assertThat(matcher.dynamicVersion()).isZero();
        assertThat(matcher.contains("引导词")).isTrue();
        assertThat(matcher.dynamicWordCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("脏词条被跳过，其余词条照常装载（一条坏数据不该让整轮同步失败）")
    void dirtyEntryIsSkipped() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        List<SensitiveWordEntry> entries = new ArrayList<>();
        entries.add(SensitiveWordEntry.of("正常词"));
        // 纯零宽字符：SensitiveWordEntry 认为非空白，但归一化后为空 → 内核规则构造失败
        entries.add(SensitiveWordEntry.of("\u200B"));
        coordinator = coordinator(matcher,
                supplierReturning(new SensitiveWordSnapshot(3, LocalDateTime.now(), true, entries)));

        assertThat(coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL)).isTrue();

        assertThat(matcher.dynamicVersion()).isEqualTo(3L);
        assertThat(matcher.contains("正常词")).isTrue();
        assertThat(matcher.dynamicWordCount()).isEqualTo(1);
    }

    // ===== 失败降级 =====

    @Test
    @DisplayName("Supplier 抛异常：不崩溃、保留静态基线、指标记 failed")
    void supplierFailureIsContained() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("广告");
        coordinator = coordinator(matcher, currentVersion -> {
            throw new IllegalStateException("governance 不可达");
        });
        Counter failed = registry.counter("stellar.sensitive.words.sync",
                "trigger", SensitiveWordSyncMetrics.TRIGGER_POLL,
                "result", SensitiveWordSyncMetrics.RESULT_FAILED);
        double before = failed.count();

        assertThatCode(() -> coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL))
                .doesNotThrowAnyException();

        assertThat(failed.count() - before).isEqualTo(1.0d);
        assertThat(matcher.dynamicVersion()).isZero();
        assertThat(matcher.contains("广告")).isTrue();
    }

    @Test
    @DisplayName("启动首拉失败后按退避重试，治理服务起来后自动追平")
    void startupRetriesUntilSuccess() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        AtomicInteger attempts = new AtomicInteger();
        coordinator = new SensitiveWordSyncCoordinator(
                matcher,
                provider(currentVersion -> {
                    if (attempts.incrementAndGet() <= 2) {
                        throw new IllegalStateException("governance 尚未就绪");
                    }
                    return Optional.of(snapshot(3, true, "追平词"));
                }),
                properties(true),
                new long[]{10L, 10L, 10L},
                executor);

        coordinator.onApplicationReady();

        await().atMost(Duration.ofSeconds(3)).until(() -> matcher.dynamicVersion() == 3L);
        assertThat(attempts.get()).isGreaterThanOrEqualTo(3);
        assertThat(matcher.contains("追平词")).isTrue();
    }

    @Test
    @DisplayName("startupRetries=false 时只试一次，不进入退避")
    void startupRetriesCanBeDisabled() throws Exception {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        AtomicInteger attempts = new AtomicInteger();
        coordinator = new SensitiveWordSyncCoordinator(
                matcher,
                provider(currentVersion -> {
                    attempts.incrementAndGet();
                    throw new IllegalStateException("governance 尚未就绪");
                }),
                properties(false),
                new long[]{10L, 10L, 10L},
                executor);

        coordinator.onApplicationReady();
        Thread.sleep(300L);

        assertThat(attempts).hasValue(1);
        assertThat(matcher.dynamicVersion()).isZero();
    }

    // ===== Single-Flight =====

    @Test
    @DisplayName("20 条并发广播最多只打 2 次 RPC（1 次立即 + 1 次追平），不是 20 次")
    void concurrentSignalsAreCoalesced() throws Exception {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<SensitiveWordSnapshot> next = new AtomicReference<>(snapshot(6, true, "并发词"));
        coordinator = coordinator(matcher, currentVersion -> {
            calls.incrementAndGet();
            // 模拟网络耗时：让并发的信号确实落在「在飞」窗口内
            sleepQuietly(50L);
            return Optional.of(next.get());
        });

        int threads = 20;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    coordinator.onSignal(6L, "SENSITIVE_WORD_CREATE");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();

        await().atMost(Duration.ofSeconds(5)).until(() -> matcher.dynamicVersion() == 6L);
        Thread.sleep(200L);

        assertThat(calls.get()).isBetween(1, 2);
        assertThat(matcher.contains("并发词")).isTrue();
    }

    @Test
    @DisplayName("过期的广播信号直接忽略：连 RPC 都不发")
    void staleSignalIsIgnoredWithoutRpc() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<SensitiveWordSnapshot> next = new AtomicReference<>(snapshot(9, true, "词"));
        coordinator = coordinator(matcher, currentVersion -> {
            calls.incrementAndGet();
            return Optional.of(next.get());
        });
        coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL);
        int callsBefore = calls.get();

        coordinator.onSignal(9L, "重复帧");
        coordinator.onSignal(3L, "迟到帧");

        assertThat(calls.get()).isEqualTo(callsBefore);
    }

    // ===== 手动重载与无 Supplier =====

    @Test
    @DisplayName("forceSync 以 afterVersion=-1 拉全量：版本号没变也重建自动机")
    void forceSyncRequestsFullSnapshot() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        AtomicReference<Long> lastAfterVersion = new AtomicReference<>();
        AtomicInteger version = new AtomicInteger(4);
        coordinator = coordinator(matcher, currentVersion -> {
            lastAfterVersion.set(currentVersion);
            return Optional.of(snapshot(version.getAndIncrement(), true, "词" + currentVersion));
        });
        coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL);
        assertThat(lastAfterVersion.get()).isZero();

        coordinator.forceSync();

        assertThat(lastAfterVersion.get()).isEqualTo(-1L);
    }

    @Test
    @DisplayName("未注册 Supplier 时全程惰性：syncNow / onSignal / poll 都不发 RPC 也不抛")
    void withoutSupplierEverythingIsInert() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("广告");
        @SuppressWarnings("unchecked")
        ObjectProvider<SensitiveWordSnapshotSupplier> emptyProvider = mock(ObjectProvider.class);
        coordinator = new SensitiveWordSyncCoordinator(matcher, emptyProvider, properties(true), new long[0], executor);

        assertThat(coordinator.hasSupplier()).isFalse();
        assertThat(coordinator.syncNow(SensitiveWordSyncMetrics.TRIGGER_POLL)).isFalse();
        assertThat(coordinator.forceSync()).isFalse();
        assertThatCode(() -> {
            coordinator.onSignal(99L, "x");
            coordinator.poll();
            coordinator.onApplicationReady();
        }).doesNotThrowAnyException();

        assertThat(matcher.dynamicVersion()).isZero();
        assertThat(matcher.contains("广告")).isTrue();
        assertThat(coordinator.isBusy()).isFalse();
    }

    // ===== 夹具 =====

    private SensitiveWordSyncCoordinator coordinator(SensitiveWordMatcher matcher,
                                                     SensitiveWordSnapshotSupplier supplier) {
        return new SensitiveWordSyncCoordinator(matcher, provider(supplier), properties(true), new long[0], executor);
    }

    private static SensitiveLexiconProperties properties(boolean startupRetries) {
        SensitiveLexiconProperties properties = new SensitiveLexiconProperties();
        properties.setStartupRetries(startupRetries);
        // 测试里不要抖动，避免用例变成概率性等待
        properties.setMaxJitterMs(0L);
        return properties;
    }

    private static SensitiveWordSnapshotSupplier supplierReturning(SensitiveWordSnapshot snapshot) {
        return currentVersion -> Optional.of(snapshot);
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<SensitiveWordSnapshotSupplier> provider(SensitiveWordSnapshotSupplier supplier) {
        ObjectProvider<SensitiveWordSnapshotSupplier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(supplier);
        return provider;
    }

    private static SensitiveWordSnapshot snapshot(long version, boolean changed, String... words) {
        List<SensitiveWordEntry> entries = new ArrayList<>(words.length);
        for (String word : words) {
            entries.add(new SensitiveWordEntry(word, SensitiveWordConstants.MATCH_MODE_CONTAINS));
        }
        return new SensitiveWordSnapshot(version, LocalDateTime.now(), changed, entries);
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

package com.stellarloft.common.sensitive;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 动态词库热替换与无锁读路径检查。
 *
 * <p>这些用例守着三件「上线后很难查」的事：
 * <ol>
 *   <li><b>版本号只增不减</b>：乱序 Pub/Sub 或慢节点回放让 v10 后到，绝不能把 v11 的词库顶掉；</li>
 *   <li><b>全量替换而非增量</b>：停用/删除某词靠「新集合里没有它」生效，若实现写成 {@code addAll}，
 *       停用会永久失效；</li>
 *   <li><b>读路径无锁且快照一致</b>：并发换版本时读者不能看到半截词库，也不能被写者阻塞。</li>
 * </ol>
 */
class SensitiveWordMatcherDynamicTest {

    @Test
    @DisplayName("动态规则生效与撤销：空集合等于清空动态词库，只留静态基线")
    void dynamicRulesTakeEffectAndCanBeWithdrawn() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("静态词");
        assertThat(matcher.contains("动态词")).isFalse();
        assertThat(matcher.dynamicVersion()).isZero();

        assertThat(matcher.updateDynamicRules(List.of(SensitiveWordRule.of("动态词")), 1L)).isTrue();
        assertThat(matcher.contains("动态词")).isTrue();
        assertThat(matcher.contains("静态词")).isTrue();
        assertThat(matcher.dynamicVersion()).isEqualTo(1L);
        assertThat(matcher.dynamicWordCount()).isEqualTo(1);
        assertThat(matcher.staticWordCount()).isEqualTo(1);
        assertThat(matcher.effectiveWordCount()).isEqualTo(2);

        // 全量替换：新集合不含「动态词」→ 立刻恢复放行（这就是停用/删除的生效机制）
        assertThat(matcher.updateDynamicRules(List.of(), 2L)).isTrue();
        assertThat(matcher.contains("动态词")).isFalse();
        assertThat(matcher.contains("静态词")).isTrue();
        assertThat(matcher.dynamicVersion()).isEqualTo(2L);
        assertThat(matcher.effectiveWordCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("null 集合等同空集合，null 元素被跳过")
    void nullCollectionClearsAndNullElementsAreSkipped() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        List<SensitiveWordRule> withNull = new ArrayList<>();
        withNull.add(null);
        withNull.add(SensitiveWordRule.of("广告"));

        assertThat(matcher.updateDynamicRules(withNull, 1L)).isTrue();
        assertThat(matcher.dynamicWordCount()).isEqualTo(1);
        assertThat(matcher.contains("广告")).isTrue();

        assertThat(matcher.updateDynamicRules(null, 2L)).isTrue();
        assertThat(matcher.dynamicWordCount()).isZero();
        assertThat(matcher.contains("广告")).isFalse();
    }

    @Test
    @DisplayName("版本号单调：迟到的旧版本被静默丢弃，词库绝不回退")
    void olderVersionsAreRejected() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        assertThat(matcher.updateDynamicRules(List.of(SensitiveWordRule.of("新词")), 11L)).isTrue();
        assertThat(matcher.contains("新词")).isTrue();

        // v10 迟到（乱序 Pub/Sub）：必须被丢弃，且不改变任何状态
        assertThat(matcher.updateDynamicRules(List.of(SensitiveWordRule.of("旧词")), 10L)).isFalse();
        assertThat(matcher.dynamicVersion()).isEqualTo(11L);
        assertThat(matcher.contains("新词")).isTrue();
        assertThat(matcher.contains("旧词")).isFalse();

        // 同版本但未强制：也视为「已处理」，返回 false
        assertThat(matcher.updateDynamicRules(List.of(SensitiveWordRule.of("别的词")), 11L)).isFalse();
        assertThat(matcher.contains("别的词")).isFalse();
    }

    @Test
    @DisplayName("force=true 只绕过「同版本跳过」，不绕过版本单调")
    void forceOnlyBypassesSameVersionSkip() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        matcher.updateDynamicRules(List.of(SensitiveWordRule.of("甲")), 5L);

        assertThat(matcher.updateDynamicRules(List.of(SensitiveWordRule.of("乙")), 5L, true)).isTrue();
        assertThat(matcher.contains("乙")).isTrue();
        assertThat(matcher.contains("甲")).isFalse();
        assertThat(matcher.dynamicVersion()).isEqualTo(5L);

        // 更旧的版本即便 force 也不能让词库回退
        assertThat(matcher.updateDynamicRules(List.of(SensitiveWordRule.of("甲")), 4L, true)).isFalse();
        assertThat(matcher.contains("乙")).isTrue();
    }

    @Test
    @DisplayName("负版本号是编程错误：直接拒绝，避免「版本 -1」被当成合法状态")
    void negativeVersionIsRejected() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        assertThatThrownBy(() -> matcher.updateDynamicRules(List.of(), -1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("版本号");
    }

    @Test
    @DisplayName("静态 ∪ 动态按归一化词条去重；同词 CONTAINS 覆盖 WHOLE_WORD（从严）")
    void mergeDeduplicatesAndPrefersContains() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("Spam,ＡＶ");
        // 静态基线里 "ＡＶ" 归一成 "av"，但静态一律 CONTAINS
        assertThat(matcher.contains("Java")).isTrue();

        // 动态侧把同一个词声明为 WHOLE_WORD：合并后必须仍是 CONTAINS（否则「Java」被放行）
        assertThat(matcher.updateDynamicRules(
                List.of(new SensitiveWordRule("av", MatchMode.WHOLE_WORD),
                        new SensitiveWordRule("SPAM", MatchMode.CONTAINS)), 1L)).isTrue();
        assertThat(matcher.effectiveWordCount()).isEqualTo(2);
        assertThat(matcher.contains("Java")).isTrue();
        assertThat(matcher.contains("spam")).isTrue();
    }

    @Test
    @DisplayName("refreshStaticWords 只换静态基线，动态规则与版本号保持不变")
    void refreshStaticWordsKeepsDynamicRules() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("旧基线");
        matcher.updateDynamicRules(List.of(SensitiveWordRule.of("动态词")), 7L);

        matcher.refreshStaticWords("新基线,动态词");

        assertThat(matcher.contains("旧基线")).isFalse();
        assertThat(matcher.contains("新基线")).isTrue();
        // 动态词与新基线里的同名词去重后只算一条
        assertThat(matcher.contains("动态词")).isTrue();
        assertThat(matcher.dynamicVersion()).isEqualTo(7L);
        assertThat(matcher.staticWordCount()).isEqualTo(2);
        assertThat(matcher.dynamicWordCount()).isEqualTo(1);
        assertThat(matcher.effectiveWordCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("loadedAt 随快照替换前进，可用来判断热更新是否真的发生过")
    void loadedAtAdvancesOnEverySnapshotSwap() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("");
        LocalDateTime before = matcher.loadedAt();
        assertThat(before).isNotNull();

        matcher.updateDynamicRules(List.of(SensitiveWordRule.of("广告")), 1L);
        LocalDateTime after = matcher.loadedAt();
        assertThat(after).isAfterOrEqualTo(before);

        // toString 不泄露词条（只暴露版本与数量）
        assertThat(matcher.toString()).contains("version=1").doesNotContain("广告");
    }

    @Test
    @DisplayName("并发读写：8 线程 × 500 次换版本，读路径不抛异常且终态一致")
    void concurrentReadWriteKeepsSnapshotConsistent() throws Exception {
        SensitiveWordMatcher matcher = new SensitiveWordMatcher("基线词");
        int threads = 8;
        int rounds = 500;
        AtomicLong version = new AtomicLong();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<Thread> workers = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            boolean writer = t % 2 == 0;
            Thread worker = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < rounds; i++) {
                        if (writer) {
                            matcher.updateDynamicRules(
                                    List.of(SensitiveWordRule.of("违禁" + i)), version.incrementAndGet());
                        } else {
                            // 读者只关心「不抛异常、不返回半截结果」：基线词必须始终命中
                            if (!matcher.contains("基线词")) {
                                throw new IllegalStateException("静态基线在并发中丢失");
                            }
                            matcher.dynamicVersion();
                            matcher.effectiveWordCount();
                        }
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                } finally {
                    done.countDown();
                }
            }, "sensitive-worker-" + t);
            workers.add(worker);
            worker.start();
        }
        start.countDown();
        assertThat(done.await(60, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        for (Thread worker : workers) {
            worker.join();
        }
        assertThat(failure.get()).isNull();

        // 收尾：用严格更大的版本号落一个已知词，验证终态可预期
        long finalVersion = version.get() + 1;
        assertThat(matcher.updateDynamicRules(List.of(SensitiveWordRule.of("终态词")), finalVersion)).isTrue();
        assertThat(matcher.dynamicVersion()).isEqualTo(finalVersion);
        assertThat(matcher.contains("终态词")).isTrue();
        assertThat(matcher.contains("基线词")).isTrue();
    }

    @Test
    @DisplayName("性能：10 万字正文的校验耗时与词表规模基本无关（对比 50 词与 5000 词）")
    void scanCostDoesNotScaleWithWordCount() {
        String text = "这是一段完全正常的技术讨论正文，没有任何违规内容。".repeat(4200);
        assertThat(text.length()).isGreaterThan(100_000);

        SensitiveWordMatcher small = new SensitiveWordMatcher("");
        small.updateDynamicRules(rules(50), 1L);
        SensitiveWordMatcher large = new SensitiveWordMatcher("");
        large.updateDynamicRules(rules(5000), 1L);

        // 预热，避免把 JIT 编译时间算进对比
        assertThat(small.contains(text)).isFalse();
        assertThat(large.contains(text)).isFalse();

        long smallNanos = bestOfThree(small, text);
        long largeNanos = bestOfThree(large, text);

        // 暴力 O(|text| × N) 实现在 100 倍词表下会慢约 100 倍；自动机应基本持平
        double ratio = (double) largeNanos / Math.max(smallNanos, 1L);
        assertThat(ratio).as("50 词=%dns, 5000 词=%dns", smallNanos, largeNanos).isLessThan(20.0);
        assertThat(largeNanos).as("10 万字单次校验应远低于 2s").isLessThan(2_000_000_000L);
    }

    private static long bestOfThree(SensitiveWordMatcher matcher, String text) {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            long start = System.nanoTime();
            matcher.contains(text);
            best = Math.min(best, System.nanoTime() - start);
        }
        return best;
    }

    /** 生成互不重叠、且都不出现在基准正文里的词条 */
    private static List<SensitiveWordRule> rules(int count) {
        List<SensitiveWordRule> rules = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rules.add(SensitiveWordRule.of("违禁词" + i));
        }
        return rules;
    }
}

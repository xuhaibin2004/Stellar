package com.stellarloft.common.sensitive;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 敏感词匹配内核（归一化 + Aho-Corasick 单遍扫描 + 无锁热替换）。
 *
 * <p>纯算法内核，不含任何 Spring 注解与日志：词条的装载由 common-web 的
 * {@code SensitiveWordMatcherConfiguration} 负责（读取 {@code stellar.moderation.sensitive-words}，
 * 逗号分隔），动态词库的拉取与协调由 common-web 的同步器负责。业务拒收策略仍由各服务自持
 * {@code SensitiveContentGuard}，本类不承载 BizException / ErrorCode。
 *
 * <p><b>规则集 = 静态基线 ∪ 动态规则</b>：静态基线来自环境变量（进程启动即固定，除非调用
 * {@link #refreshStaticWords(String)}），动态规则来自数据库词库（通过
 * {@link #updateDynamicRules(Collection, long)} 全量替换）。合并按归一化词条去重，
 * 同一词条 {@link MatchMode#CONTAINS} 覆盖 {@link MatchMode#WHOLE_WORD}（从严）。
 *
 * <p><b>读路径完全无锁</b>：{@link #contains(String...)} 只在入口取一次
 * {@code AtomicReference} 快照，之后所有判定都基于该不可变快照。写路径（动态规则热替换）
 * 在私有监视器内完成「归一化 → 合并 → 编译自动机 → 原子换指针」，读者要么看到旧快照、
 * 要么看到新快照，绝不会看到「词表换了一半」的中间态。
 *
 * <p><b>版本号单调</b>：动态规则的 {@code version} 只增不减。迟到的旧版本（乱序 Pub/Sub、
 * 慢节点回放）会被静默丢弃，避免「先到的 v11 被后到的 v10 覆盖」这种词库回退。
 *
 * <p><b>保密纪律</b>：本类不提供任何返回词条列表的方法，{@link #toString()} 也不输出词条。
 * 需要观测时只暴露数量与版本号（见 {@link #wordCount()} / {@link #dynamicVersion()} 等）。
 */
public final class SensitiveWordMatcher {

    /** 写路径监视器：仅用于串行化「编译 + 换指针」，读路径不触碰 */
    private final Object reloadMonitor = new Object();

    /** 当前生效快照：读路径唯一的数据来源 */
    private final AtomicReference<WordSnapshot> snapshotRef;

    /** 静态基线（环境变量），可被 {@link #refreshStaticWords(String)} 整体替换 */
    private List<SensitiveWordRule> staticRules;

    /** 动态规则（数据库词库），可被 {@link #updateDynamicRules(Collection, long)} 整体替换 */
    private List<SensitiveWordRule> dynamicRules = List.of();

    public SensitiveWordMatcher(String configured) {
        this.staticRules = parse(configured);
        this.snapshotRef = new AtomicReference<>(buildSnapshot(0L, staticRules, dynamicRules));
    }

    /**
     * 任一文本命中任一词条即为 {@code true}；{@code null} / 空文本与空词库都视为通过。
     *
     * <p>每个入参先归一化（NFKC + 去零宽 + 小写）再交给自动机，因此全角 {@code "Ｓｐａｍ"}
     * 与零宽拆字 {@code "赌\u200B博"} 都能被拦下。
     */
    public boolean contains(String... texts) {
        if (texts == null) {
            return false;
        }
        WordSnapshot snapshot = snapshotRef.get();
        if (snapshot.effectiveWordCount() == 0) {
            return false;
        }
        for (String text : texts) {
            if (text == null || text.isEmpty()) {
                continue;
            }
            String normalized = SensitiveWordNormalizer.normalize(text);
            if (normalized.isEmpty()) {
                continue;
            }
            if (snapshot.automaton().matchesAny(normalized)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 全量替换动态规则并热生效（版本号非单调时静默跳过）。
     *
     * <p>入参是<b>全量</b>规则集而非增量：停用与删除某个词，靠的是新集合里不再包含它。
     * 传空集合等于「清空动态规则、只保留静态基线」，这正是词库被清空时的正确语义。
     *
     * @param rules   新的动态规则集合，{@code null} 等同空集合
     * @param version 新的动态版本号（必须 ≥ 0）
     * @return 是否真的换了快照：版本号更旧、或同版本且未强制刷新时返回 {@code false}
     */
    public boolean updateDynamicRules(Collection<SensitiveWordRule> rules, long version) {
        return updateDynamicRules(rules, version, false);
    }

    /**
     * 同上，但允许「同版本强制重编译」。
     *
     * <p>强制刷新只绕过「同版本跳过」这一条，<b>不绕过版本单调</b>：更旧的版本永远被拒绝。
     * 该入口留给「管理员手动重载」这类「版本号没变但要求立刻重建」的场景。
     */
    public boolean updateDynamicRules(Collection<SensitiveWordRule> rules, long version, boolean force) {
        if (version < 0) {
            throw new IllegalArgumentException("动态词库版本号不能为负: " + version);
        }
        List<SensitiveWordRule> sanitized = sanitize(rules);
        synchronized (reloadMonitor) {
            WordSnapshot current = snapshotRef.get();
            if (version < current.dynamicVersion()) {
                // 乱序/回放：绝不允许词库版本回退
                return false;
            }
            if (version == current.dynamicVersion() && !force) {
                return false;
            }
            this.dynamicRules = sanitized;
            snapshotRef.set(buildSnapshot(version, staticRules, sanitized));
            return true;
        }
    }

    /**
     * 整体替换静态基线（环境变量热补丁），动态规则与动态版本号保持不变。
     *
     * <p>静态基线属于「运维兜底」，没有自己的版本号：它的变化不推进
     * {@link #dynamicVersion()}，只影响有效词数。
     */
    public void refreshStaticWords(String configured) {
        List<SensitiveWordRule> refreshed = parse(configured);
        synchronized (reloadMonitor) {
            this.staticRules = refreshed;
            snapshotRef.set(buildSnapshot(snapshotRef.get().dynamicVersion(), refreshed, dynamicRules));
        }
    }

    /** 生效词条总数（静态 ∪ 动态，去重后）；供自检与测试断言，不暴露词本身 */
    public int wordCount() {
        return snapshotRef.get().effectiveWordCount();
    }

    /** 与 {@link #wordCount()} 同值；新代码用这个更具语义的名字，{@code wordCount()} 保留向后兼容 */
    public int effectiveWordCount() {
        return snapshotRef.get().effectiveWordCount();
    }

    /** 静态基线词条数 */
    public int staticWordCount() {
        return snapshotRef.get().staticWordCount();
    }

    /** 动态规则词条数（去重后，未与静态合并前） */
    public int dynamicWordCount() {
        return snapshotRef.get().dynamicWordCount();
    }

    /** 当前生效的动态词库版本号（无动态规则时为 0） */
    public long dynamicVersion() {
        return snapshotRef.get().dynamicVersion();
    }

    /** 当前快照的编译时间（观测用：判断热更新是否真的发生过） */
    public LocalDateTime loadedAt() {
        return snapshotRef.get().loadedAt();
    }

    /** 刻意不输出词条：本对象可能被日志框架或异常消息意外打印 */
    @Override
    public String toString() {
        WordSnapshot snapshot = snapshotRef.get();
        return "SensitiveWordMatcher[version=" + snapshot.dynamicVersion()
                + ", effective=" + snapshot.effectiveWordCount() + "]";
    }

    // ===== 内部：快照与编译 =====

    /**
     * 不可变快照。自动机已按「静态 ∪ 动态」编译完毕，读路径只做一次 {@code get()}。
     */
    private record WordSnapshot(long dynamicVersion, int staticWordCount, int dynamicWordCount,
            int effectiveWordCount, AhoCorasickAutomaton automaton, LocalDateTime loadedAt) {
    }

    private static WordSnapshot buildSnapshot(long version, List<SensitiveWordRule> staticRules,
            List<SensitiveWordRule> dynamicRules) {
        List<SensitiveWordRule> merged = merge(staticRules, dynamicRules);
        return new WordSnapshot(version, staticRules.size(), dynamicRules.size(), merged.size(),
                AhoCorasickAutomaton.compile(merged), LocalDateTime.now());
    }

    /**
     * 合并静态与动态规则：按归一化词条去重，同词 {@code CONTAINS} 覆盖 {@code WHOLE_WORD}。
     *
     * <p>「从严合并」而不是「后者覆盖前者」：静态基线通常是运维临时加急词，动态词库是长期词表，
     * 两者对同一个词给出不同模式时，宽松的一方若生效就等于给了一条绕过路径。
     */
    private static List<SensitiveWordRule> merge(List<SensitiveWordRule> staticRules,
            List<SensitiveWordRule> dynamicRules) {
        Map<String, MatchMode> merged = new LinkedHashMap<>();
        for (SensitiveWordRule rule : staticRules) {
            merged.merge(rule.word(), rule.matchMode(), SensitiveWordMatcher::stricter);
        }
        for (SensitiveWordRule rule : dynamicRules) {
            merged.merge(rule.word(), rule.matchMode(), SensitiveWordMatcher::stricter);
        }
        List<SensitiveWordRule> result = new ArrayList<>(merged.size());
        merged.forEach((word, mode) -> result.add(new SensitiveWordRule(word, mode)));
        return List.copyOf(result);
    }

    private static MatchMode stricter(MatchMode left, MatchMode right) {
        return left == MatchMode.CONTAINS || right == MatchMode.CONTAINS ? MatchMode.CONTAINS : MatchMode.WHOLE_WORD;
    }

    private static List<SensitiveWordRule> sanitize(Collection<SensitiveWordRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return List.of();
        }
        List<SensitiveWordRule> result = new ArrayList<>(rules.size());
        for (SensitiveWordRule rule : rules) {
            if (rule != null && !rule.word().isEmpty()) {
                result.add(rule);
            }
        }
        return List.copyOf(result);
    }

    /** 逗号分隔 → trim → 归一化 → 去空 → 去重（保持配置顺序，默认 CONTAINS） */
    private static List<SensitiveWordRule> parse(String configured) {
        if (configured == null || configured.isBlank()) {
            return List.of();
        }
        Map<String, SensitiveWordRule> unique = new LinkedHashMap<>();
        for (String raw : Arrays.asList(configured.split(","))) {
            String normalized = SensitiveWordNormalizer.normalizeWord(raw);
            if (!normalized.isEmpty()) {
                unique.putIfAbsent(normalized, new SensitiveWordRule(normalized, MatchMode.CONTAINS));
            }
        }
        return List.copyOf(unique.values());
    }
}

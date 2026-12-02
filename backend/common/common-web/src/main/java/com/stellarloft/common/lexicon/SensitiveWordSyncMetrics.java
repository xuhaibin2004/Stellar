package com.stellarloft.common.lexicon;

import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Metrics;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 词库同步的可观测指标（对齐 {@code BlockMetrics} 的静态工具风格）。
 *
 * <p><b>标签只有有限枚举</b>：{@code trigger} 取 {@link #TRIGGER_STARTUP} 等 6 个之一，
 * {@code result} 取 {@link #RESULT_UPDATED} 等 3 个之一。绝不允许把版本号、词条、用户输入
 * 塞进标签——那是高基数，会把指标后端打爆，也可能把敏感词写进监控系统。
 *
 * <p><b>Gauge 每个 JVM 只注册一次</b>：Micrometer 的全局注册表按 id 去重，但重复注册同名
 * Gauge 在不同版本上的行为不一致（有的替换、有的保留首个）。用 {@link AtomicBoolean} 显式
 * 保证只绑一次；多上下文测试里 Gauge 会指向首个上下文，这只影响观测、不影响任何断言
 * （用例只断言 Counter 增量）。
 */
public final class SensitiveWordSyncMetrics {

    /** 触发源：应用启动后的首次拉取 */
    public static final String TRIGGER_STARTUP = "startup";
    /** 触发源：收到 Redis Pub/Sub 广播 */
    public static final String TRIGGER_PUBSUB = "pubsub";
    /** 触发源：周期版本对账 */
    public static final String TRIGGER_POLL = "poll";
    /** 触发源：本机写完词库后的即时重载（治理服务自用） */
    public static final String TRIGGER_LOCAL = "local";
    /** 触发源：Redis 订阅恢复后的补偿拉取 */
    public static final String TRIGGER_REDIS_RECONNECTED = "redis_reconnected";
    /** 触发源：管理员手动重载 */
    public static final String TRIGGER_MANUAL = "manual";

    /** 结果：内核被替换 */
    public static final String RESULT_UPDATED = "updated";
    /** 结果：版本未前进，未动内核 */
    public static final String RESULT_UNCHANGED = "unchanged";
    /** 结果：拉取失败（异常被兜住） */
    public static final String RESULT_FAILED = "failed";

    private static final String SYNC_COUNTER = "stellar.sensitive.words.sync";
    private static final String EFFECTIVE_GAUGE = "stellar.sensitive.words.effective";
    private static final String VERSION_GAUGE = "stellar.sensitive.words.version";

    private static final AtomicBoolean GAUGES_REGISTERED = new AtomicBoolean(false);

    private SensitiveWordSyncMetrics() {
    }

    /** 记一次同步尝试（无论成功与否都要记，否则「同步全挂」在指标上看不见） */
    public static void recordSync(String trigger, String result) {
        Counter counter = Metrics.counter(SYNC_COUNTER, "trigger", trigger, "result", result);
        counter.increment();
    }

    /**
     * 绑定两个 Gauge：当前有效词数、当前动态版本号。
     *
     * <p>只在第一次调用时真正注册。Gauge 通过 {@link SensitiveWordMatcher} 的 getter 取值，
     * 因此热替换后读数会立刻跟着变，不需要重新注册。
     */
    public static void registerGauges(SensitiveWordMatcher matcher) {
        if (matcher == null || !GAUGES_REGISTERED.compareAndSet(false, true)) {
            return;
        }
        Gauge.builder(EFFECTIVE_GAUGE, matcher, SensitiveWordMatcher::effectiveWordCount)
                .description("当前生效的敏感词条总数（静态基线 ∪ 动态词库）")
                .register(Metrics.globalRegistry);
        Gauge.builder(VERSION_GAUGE, matcher, SensitiveWordMatcher::dynamicVersion)
                .description("当前生效的动态词库版本号")
                .register(Metrics.globalRegistry);
    }
}

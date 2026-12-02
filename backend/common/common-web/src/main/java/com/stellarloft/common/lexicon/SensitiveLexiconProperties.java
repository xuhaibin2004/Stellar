package com.stellarloft.common.lexicon;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 动态敏感词词库的同步参数。
 *
 * <p><b>为什么前缀必须是 {@code stellar.moderation.sensitive-lexicon} 而不是
 * {@code stellar.moderation.sensitive-words}</b>：后者在各服务 YAML 里已经是<b>标量字符串</b>
 * （{@code sensitive-words: ${STELLAR_SENSITIVE_WORDS:}}），一旦在同一键下再挂
 * {@code .enabled} / {@code .sync-interval-ms} 子键，Spring 的 YAML 绑定会直接抛
 * {@code BindException}（同一个键既被当作 String 又被当作对象）。因此动态词库的参数
 * 全部收在独立的兄弟前缀下。
 *
 * <p>全部字段都有生产默认值：服务什么都不配，也能拿到「启动首拉 + 30s 兜底对账 + 300ms 抖动」
 * 的标准行为；需要灰度时只改 {@link #enabled} / {@link #syncEnabled} 即可。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "stellar.moderation.sensitive-lexicon")
public class SensitiveLexiconProperties {

    /**
     * 动态拉取总开关。设为 {@code false} 时协调器、订阅管理器、Redis 发布器全部不注册，
     * 系统完全退回「启动环境变量静态词表」模式（阶段一之前的行为）。
     */
    private boolean enabled = true;

    /**
     * 后台周期对账开关。
     *
     * <p>关掉它只保留「启动首拉 + Pub/Sub 推送」，适合单实例或 Redis 绝对可靠的环境；
     * 关掉后 Redis 丢包 / 停服将导致词库长期陈旧，<b>生产不建议关闭</b>。
     */
    private boolean syncEnabled = true;

    /** 周期版本对账间隔（毫秒）。Redis 不可用时的最终一致收敛上限就是这个值 */
    private long syncIntervalMs = 30_000L;

    /** 首次周期对账的延迟（毫秒）。给治理服务留出启动时间，避免冷启动时全站同时打过去 */
    private long syncInitialDelayMs = 15_000L;

    /**
     * 收到 Pub/Sub 广播后的随机延迟上限（毫秒）。
     *
     * <p>10+ 实例同时收到同一条广播时，若各自立即回源，治理服务会瞬间吃到 10+ 个并发快照请求。
     * 抖动把这一波摊平到 {@code [0, maxJitterMs]} 区间内；设为 0 表示不抖动（测试用）。
     */
    private long maxJitterMs = 300L;

    /**
     * 启动首拉失败时是否做有界重试（{@code 2s / 5s / 10s} 三档）。
     *
     * <p>典型场景：content 比 governance 先起来。首拉失败属正常现象，退避重试后自然收敛；
     * 设为 {@code false} 则只尝试一次，等 30s 周期对账兜底。
     */
    private boolean startupRetries = true;
}

package com.stellarloft.identity.support;

import com.stellarloft.common.api.BizException;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * 登录限流抽象：时间窗内尝试次数超限后拒绝（返回 429/30002）。
 *
 * <p>两个层次：
 * <ul>
 *   <li>默认策略（{@link #tryAcquire(String)} 等）——登录主键（IP + 账号），
 *       阈值固定 5 次 / 1 分钟；</li>
 *   <li>显式策略（带 {@code limit}/{@code window} 的重载）——纯账号维度与纯 IP 维度，
 *       阈值与窗口由调用方决定，用于挡住「分布式代理池打同一账号」与「单 IP 撞库海量账号」。</li>
 * </ul>
 *
 * <p>实现：{@link InMemoryLoginRateLimiter}（单机）与 {@link RedisLoginRateLimiter}（多实例共享）。
 */
public interface LoginRateLimiter {

    /**
     * 默认策略（5 次 / 1 分钟）：原子完成「检查 + 占位」，超限抛 BizException(30002)。
     */
    void tryAcquire(String key);

    /** 登录成功后清零 */
    void reset(String key);

    /**
     * 批量清零（登录三维度共用 Redis hash tag 时由实现重写）。
     */
    default void resetAll(List<String> keys) {
        if (keys != null) {
            keys.forEach(this::reset);
        }
    }

    /**
     * 显式策略：原子完成「检查 + 占位」，窗口内尝试次数已达 {@code limit} 时抛 BizException(30002)。
     *
     * @param limit  窗口内允许的最大尝试次数；&lt;= 0 视为不放行
     * @param window 滑动窗口长度
     */
    void tryAcquire(String key, int limit, Duration window);

    /** 多维度联合限流规则 */
    record Dimension(String key, int limit, Duration window) {
        public Dimension {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("限流维度 key 不能为空");
            }
            Objects.requireNonNull(window, "限流窗口不能为 null");
        }
    }

    /**
     * 多维度原子「预检 + 占位」：全部维度未达上限时原子记录本次尝试，
     * 任一维度超限时抛出 {@link BizException} (429/30002) 且不污染任何维度计数。
     */
    void tryAcquireAll(List<Dimension> dimensions);
}

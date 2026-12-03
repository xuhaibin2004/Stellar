package com.stellarloft.governance.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.RedisSlidingWindow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 多实例申诉频控：计数放 Redis，跨实例共享（语义同 {@link InMemoryAppealRateLimiter}）。
 *
 * <p><b>必须用两个独立 key 前缀</b>：滑动窗口的 {@code max} / {@code window} 参与计数语义，
 * 同一 key 先后用 1 分钟和 24 小时两种窗口调用会互相污染计数。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisAppealRateLimiter implements AppealRateLimiter {

    /** 1 分钟窗口的键空间前缀 */
    private static final String MINUTE_PREFIX = "rl:governance:appeal:min:";

    /** 24 小时窗口的键空间前缀 */
    private static final String DAILY_PREFIX = "rl:governance:appeal:day:";

    private static final Duration MINUTE_WINDOW = Duration.ofMinutes(1);

    private static final Duration DAY_WINDOW = Duration.ofHours(24);

    private final RedisSlidingWindow window;
    private final int maxPerMinute;
    private final int maxPerDay;

    /** 生产装配：阈值由 {@code stellar.governance.appeal.rate-limit.*} 注入 */
    @Autowired
    public RedisAppealRateLimiter(
            RedisSlidingWindow window,
            @Value("${stellar.governance.appeal.rate-limit.max-per-minute:2}") int maxPerMinute,
            @Value("${stellar.governance.appeal.rate-limit.max-per-day:5}") int maxPerDay) {
        this.window = window;
        this.maxPerMinute = maxPerMinute;
        this.maxPerDay = maxPerDay;
    }

    /** 单测 / 手工装配：默认阈值（2 / 5），与 {@link InMemoryAppealRateLimiter} 保持一致 */
    public RedisAppealRateLimiter(RedisSlidingWindow window) {
        this(window, InMemoryAppealRateLimiter.DEFAULT_MAX_PER_MINUTE,
                InMemoryAppealRateLimiter.DEFAULT_MAX_PER_DAY);
    }

    @Override
    public void tryAcquire(Long userId) {
        if (userId == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "申诉人不能为空");
        }
        if (!window.tryAcquire(MINUTE_PREFIX + userId, maxPerMinute, MINUTE_WINDOW)
                || !window.tryAcquire(DAILY_PREFIX + userId, maxPerDay, DAY_WINDOW)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "申诉太频繁，请稍后再试");
        }
    }
}

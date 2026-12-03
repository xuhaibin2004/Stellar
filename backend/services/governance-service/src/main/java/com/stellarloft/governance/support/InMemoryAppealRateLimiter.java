package com.stellarloft.governance.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.InMemorySlidingWindow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * 申诉频控的内存实现：两个独立滑动窗口（1 分钟 / 24 小时）。
 *
 * <p>刻意用<b>两个 {@link InMemorySlidingWindow} 实例</b>而不是「同一实例 + key 前缀」：
 * 滑动窗口会把 {@code max(windowMillis)} 记在 key 状态里，同一 key 先后用 1 分钟和 24 小时
 * 两种窗口调用会互相污染淘汰边界（短窗口把长窗口的时间戳全淘汰掉）。
 *
 * <p>{@code stellar.redis.enabled=true} 时由 {@link RedisAppealRateLimiter} 接管（多实例共享计数）。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryAppealRateLimiter implements AppealRateLimiter {

    /** 默认 1 分钟上限（与 application.yml 的默认值一致） */
    public static final int DEFAULT_MAX_PER_MINUTE = 2;

    /** 默认 24 小时上限（与 application.yml 的默认值一致） */
    public static final int DEFAULT_MAX_PER_DAY = 5;

    /** 短窗口长度 */
    private static final Duration MINUTE_WINDOW = Duration.ofMinutes(1);

    /** 长窗口长度 */
    private static final Duration DAY_WINDOW = Duration.ofHours(24);

    private final InMemorySlidingWindow minuteWindow;
    private final InMemorySlidingWindow dailyWindow;
    private final int maxPerMinute;
    private final int maxPerDay;

    public InMemoryAppealRateLimiter() {
        this(Clock.systemDefaultZone(), DEFAULT_MAX_PER_MINUTE, DEFAULT_MAX_PER_DAY);
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryAppealRateLimiter(Clock clock) {
        this(clock, DEFAULT_MAX_PER_MINUTE, DEFAULT_MAX_PER_DAY);
    }

    /** 生产装配：阈值由 {@code stellar.governance.appeal.rate-limit.*} 注入 */
    @Autowired
    public InMemoryAppealRateLimiter(
            @Value("${stellar.governance.appeal.rate-limit.max-per-minute:2}") int maxPerMinute,
            @Value("${stellar.governance.appeal.rate-limit.max-per-day:5}") int maxPerDay) {
        this(Clock.systemDefaultZone(), maxPerMinute, maxPerDay);
    }

    /** 单测注入固定时钟 + 自定义阈值 */
    public InMemoryAppealRateLimiter(Clock clock, int maxPerMinute, int maxPerDay) {
        this.minuteWindow = new InMemorySlidingWindow(clock);
        this.dailyWindow = new InMemorySlidingWindow(clock);
        this.maxPerMinute = maxPerMinute;
        this.maxPerDay = maxPerDay;
    }

    @Override
    public void tryAcquire(Long userId) {
        if (userId == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "申诉人不能为空");
        }
        String key = String.valueOf(userId);
        // 两个窗口各自独立判定：任一超限即拒绝（先判短窗口，命中率更高、少一次长窗口淘汰）
        if (!minuteWindow.tryAcquire(key, maxPerMinute, MINUTE_WINDOW)
                || !dailyWindow.tryAcquire(key, maxPerDay, DAY_WINDOW)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "申诉太频繁，请稍后再试");
        }
    }
}

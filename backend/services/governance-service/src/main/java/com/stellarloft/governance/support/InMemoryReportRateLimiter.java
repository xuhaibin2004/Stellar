package com.stellarloft.governance.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.InMemorySlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * 举报频控的内存实现：滑动窗口计数（结构与 InMemoryCommentRateLimiter 一致）。
 *
 * <p>{@code stellar.redis.enabled=true} 时由 {@link RedisReportRateLimiter} 接管（多实例共享计数）。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryReportRateLimiter implements ReportRateLimiter {

    /** 窗口内最大举报数 */
    public static final int MAX_REPORTS = 20;

    /** 滑动窗口长度：1 小时 */
    public static final long WINDOW_MILLIS = 3_600_000L;

    private final InMemorySlidingWindow window;

    public InMemoryReportRateLimiter() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryReportRateLimiter(Clock clock) {
        this.window = new InMemorySlidingWindow(clock);
    }

    @Override
    public void tryAcquire(Long userId) {
        if (!window.tryAcquire(String.valueOf(userId), MAX_REPORTS, Duration.ofMillis(WINDOW_MILLIS))) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "举报太频繁，请稍后再试");
        }
    }
}

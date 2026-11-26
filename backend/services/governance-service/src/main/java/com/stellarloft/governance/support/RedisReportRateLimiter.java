package com.stellarloft.governance.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.RedisSlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 多实例举报频控：计数放 Redis，跨实例共享（语义同 {@link InMemoryReportRateLimiter}）。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisReportRateLimiter implements ReportRateLimiter {

    /** 窗口内最大举报数 */
    static final int MAX_REPORTS = 20;

    /** 滑动窗口长度：1 小时 */
    static final Duration WINDOW = Duration.ofHours(1);

    /** 键空间前缀：区分服务与用途 */
    private static final String KEY_PREFIX = "rl:governance:report:";

    private final RedisSlidingWindow window;

    public RedisReportRateLimiter(RedisSlidingWindow window) {
        this.window = window;
    }

    @Override
    public void tryAcquire(Long userId) {
        if (!window.tryAcquire(KEY_PREFIX + userId, MAX_REPORTS, WINDOW)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "举报太频繁，请稍后再试");
        }
    }
}

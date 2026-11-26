package com.stellarloft.content.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.InMemorySlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * 上传频控的内存实现：滑动窗口计数（结构同 InMemoryLoginRateLimiter）。
 *
 * <p>{@code stellar.redis.enabled=true} 时由 {@link RedisUploadRateLimiter} 接管（多实例共享计数）。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryUploadRateLimiter implements UploadRateLimiter {

    /** 窗口内最大上传次数 */
    static final int MAX_UPLOADS = 10;

    /** 滑动窗口长度：1 分钟 */
    static final long WINDOW_MILLIS = 60_000L;

    private final InMemorySlidingWindow window;

    public InMemoryUploadRateLimiter() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryUploadRateLimiter(Clock clock) {
        this.window = new InMemorySlidingWindow(clock);
    }

    @Override
    public void tryAcquire(Long userId) {
        if (!window.tryAcquire(String.valueOf(userId), MAX_UPLOADS, Duration.ofMillis(WINDOW_MILLIS))) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "上传太频繁，请稍后再试");
        }
    }
}

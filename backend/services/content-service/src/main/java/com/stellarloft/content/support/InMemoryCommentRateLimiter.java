package com.stellarloft.content.support;

import com.stellarloft.content.support.CommentRateLimiter;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.InMemorySlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * 评论频控的内存实现：滑动窗口计数（结构与 InMemoryUploadRateLimiter 一致）。
 *
 * <p>{@code stellar.redis.enabled=true} 时由 {@link RedisCommentRateLimiter} 接管（多实例共享计数）。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryCommentRateLimiter implements CommentRateLimiter {

    /** 窗口内最大评论数 */
    static final int MAX_COMMENTS = 5;

    /** 滑动窗口长度：1 分钟 */
    static final long WINDOW_MILLIS = 60_000L;

    private final InMemorySlidingWindow window;

    public InMemoryCommentRateLimiter() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟，避免 Thread.sleep */
    public InMemoryCommentRateLimiter(Clock clock) {
        this.window = new InMemorySlidingWindow(clock);
    }

    @Override
    public void tryAcquire(Long userId) {
        if (!window.tryAcquire(String.valueOf(userId), MAX_COMMENTS, Duration.ofMillis(WINDOW_MILLIS))) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "评论太频繁，请稍后再试");
        }
    }
}

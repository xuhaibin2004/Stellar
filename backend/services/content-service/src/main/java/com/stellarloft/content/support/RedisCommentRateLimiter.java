package com.stellarloft.content.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.RedisSlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 多实例评论频控：计数放 Redis，跨实例共享（语义同 {@link InMemoryCommentRateLimiter}）。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisCommentRateLimiter implements CommentRateLimiter {

    /** 窗口内最大评论数 */
    static final int MAX_COMMENTS = 5;

    /** 滑动窗口长度：1 分钟 */
    static final Duration WINDOW = Duration.ofSeconds(60);

    /** 键空间前缀：区分服务与用途 */
    private static final String KEY_PREFIX = "rl:content:comment:";

    private final RedisSlidingWindow window;

    public RedisCommentRateLimiter(RedisSlidingWindow window) {
        this.window = window;
    }

    @Override
    public void tryAcquire(Long userId) {
        if (!window.tryAcquire(KEY_PREFIX + userId, MAX_COMMENTS, WINDOW)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "评论太频繁，请稍后再试");
        }
    }
}

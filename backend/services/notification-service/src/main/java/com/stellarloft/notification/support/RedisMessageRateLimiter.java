package com.stellarloft.notification.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.RedisSlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 多实例私信频控：计数放 Redis，跨实例共享（语义同 {@link InMemoryMessageRateLimiter}）。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisMessageRateLimiter implements MessageRateLimiter {

    /** 窗口内最大发送条数 */
    static final int MAX_MESSAGES = 20;

    /** 滑动窗口长度：1 分钟 */
    static final Duration WINDOW = Duration.ofSeconds(60);

    /** 键空间前缀：区分服务与用途 */
    private static final String KEY_PREFIX = "rl:notification:message:";

    private final RedisSlidingWindow window;

    public RedisMessageRateLimiter(RedisSlidingWindow window) {
        this.window = window;
    }

    @Override
    public void tryAcquire(Long userId) {
        if (!window.tryAcquire(KEY_PREFIX + userId, MAX_MESSAGES, WINDOW)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "发送太频繁，请稍后再试");
        }
    }
}

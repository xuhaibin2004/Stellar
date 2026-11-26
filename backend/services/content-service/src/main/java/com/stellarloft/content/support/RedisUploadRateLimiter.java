package com.stellarloft.content.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.RedisSlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 多实例上传频控：计数放 Redis，跨实例共享（语义同 {@link InMemoryUploadRateLimiter}）。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisUploadRateLimiter implements UploadRateLimiter {

    /** 窗口内最大上传次数 */
    static final int MAX_UPLOADS = 10;

    /** 滑动窗口长度：1 分钟 */
    static final Duration WINDOW = Duration.ofSeconds(60);

    /** 键空间前缀：区分服务与用途 */
    private static final String KEY_PREFIX = "rl:content:upload:";

    private final RedisSlidingWindow window;

    public RedisUploadRateLimiter(RedisSlidingWindow window) {
        this.window = window;
    }

    @Override
    public void tryAcquire(Long userId) {
        if (!window.tryAcquire(KEY_PREFIX + userId, MAX_UPLOADS, WINDOW)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS, "上传太频繁，请稍后再试");
        }
    }
}

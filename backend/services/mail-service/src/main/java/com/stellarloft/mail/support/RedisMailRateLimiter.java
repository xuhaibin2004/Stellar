package com.stellarloft.mail.support;

import com.stellarloft.common.redis.RedisSlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/** 多实例邮件频控。 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisMailRateLimiter implements MailRateLimiter {

    private static final String KEY_PREFIX = "rl:mail:";

    private final RedisSlidingWindow window;

    public RedisMailRateLimiter(RedisSlidingWindow window) {
        this.window = window;
    }

    @Override
    public boolean tryAcquire(Long userId, String bucket, int limit, Duration window) {
        return this.window.tryAcquire(KEY_PREFIX + userId + ":" + bucket, limit, window);
    }

    @Override
    public boolean tryAcquireAll(Long userId, List<Dimension> dimensions) {
        if (dimensions == null || dimensions.isEmpty()) {
            return true;
        }
        List<RedisSlidingWindow.LimitRule> rules = dimensions.stream()
                .map(d -> new RedisSlidingWindow.LimitRule(
                        KEY_PREFIX + userId + ":" + d.bucket(), d.limit(), d.window()))
                .toList();
        return window.tryAcquireAll(rules, KEY_PREFIX + userId);
    }
}

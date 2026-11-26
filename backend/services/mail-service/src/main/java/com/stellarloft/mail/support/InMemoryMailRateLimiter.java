package com.stellarloft.mail.support;

import com.stellarloft.common.redis.InMemorySlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/** 单机邮件频控。 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryMailRateLimiter implements MailRateLimiter {

    private static final String KEY_PREFIX = "rl:mail:";

    private final InMemorySlidingWindow window;

    public InMemoryMailRateLimiter() {
        this(Clock.systemDefaultZone());
    }

    /** 单测注入固定时钟 */
    public InMemoryMailRateLimiter(Clock clock) {
        this.window = new InMemorySlidingWindow(clock);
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
        List<InMemorySlidingWindow.LimitRule> rules = dimensions.stream()
                .map(d -> new InMemorySlidingWindow.LimitRule(
                        KEY_PREFIX + userId + ":" + d.bucket(), d.limit(), d.window()))
                .toList();
        return window.tryAcquireAll(rules);
    }
}

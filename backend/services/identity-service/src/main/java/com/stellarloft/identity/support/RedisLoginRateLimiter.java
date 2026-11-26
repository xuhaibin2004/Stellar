package com.stellarloft.identity.support;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.redis.RedisSlidingWindow;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * 多实例登录限流：计数放 Redis（ZSET 滑动窗口），各实例看到同一份尝试次数。
 * 语义与 {@link InMemoryLoginRateLimiter} 完全一致：默认策略 5 次 / 1 分钟，成功登录清零；
 * 带 {@code limit}/{@code window} 的重载供纯账号 / 纯 IP 维度使用。
 */
@Component
@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")
public class RedisLoginRateLimiter implements LoginRateLimiter {

    /** 窗口内最大尝试次数（与内存实现同口径） */
    static final int MAX_FAILURES = 5;

    /** 滑动窗口长度：1 分钟 */
    static final Duration WINDOW = Duration.ofSeconds(60);

    /** 键空间前缀：区分服务与用途，避免不同服务共用裸 userId 撞车 */
    private static final String KEY_PREFIX = "rl:identity:login:";
    /** 三维度联合限流必须同槽；固定全局 tag 保证 IP/账号维度不被拆分 */
    private static final String LOGIN_HASH_TAG = "rl:identity:login";

    private final RedisSlidingWindow window;

    public RedisLoginRateLimiter(RedisSlidingWindow window) {
        this.window = window;
    }

    @Override
    public void tryAcquire(String key) {
        tryAcquire(key, MAX_FAILURES, WINDOW);
    }

    @Override
    public void reset(String key) {
        window.clear(KEY_PREFIX + key);
    }

    @Override
    public void tryAcquire(String key, int limit, Duration window) {
        if (limit <= 0) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
        if (!this.window.tryAcquire(KEY_PREFIX + key, limit, window)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
    }

    @Override
    public void resetAll(List<String> keys) {
        if (keys == null) {
            return;
        }
        for (String key : keys) {
            this.window.clear(RedisSlidingWindow.tagKey(KEY_PREFIX + key, LOGIN_HASH_TAG));
        }
    }

    @Override
    public void tryAcquireAll(List<Dimension> dimensions) {
        if (dimensions == null || dimensions.isEmpty()) {
            return;
        }
        List<RedisSlidingWindow.LimitRule> rules = dimensions.stream()
                .map(d -> new RedisSlidingWindow.LimitRule(KEY_PREFIX + d.key(), d.limit(), d.window()))
                .toList();
        if (!this.window.tryAcquireAll(rules, LOGIN_HASH_TAG)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
    }
}

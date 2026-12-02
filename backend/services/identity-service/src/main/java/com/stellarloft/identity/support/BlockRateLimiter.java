package com.stellarloft.identity.support;

import java.time.Duration;

/**
 * 屏蔽操作频控（拉黑 / 解除拉黑，按用户维度）；单机内存实现，多实例需换 Redis。
 */
public interface BlockRateLimiter {

    /**
     * 滑动窗口限流：窗口内已放行 &gt;= limit 时返回 false；否则记录一次并返回 true。
     * limit &lt;= 0 恒 false（防御式，正常配置不会传 0）。
     */
    boolean tryAcquire(String key, int limit, Duration window);
}

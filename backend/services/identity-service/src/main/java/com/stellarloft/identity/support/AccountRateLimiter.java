package com.stellarloft.identity.support;

import java.time.Duration;

/**
 * 账号安全 IP 维度限流（找回密码 / 重置密码）；单机内存实现，多实例需换 Redis。
 */
public interface AccountRateLimiter {

    /**
     * 滑动窗口限流：窗口内已放行 >= limit 时返回 false；否则记录一次并返回 true。
     * limit <= 0 恒 false（防御式，正常配置不会传 0）。
     */
    boolean tryAcquire(String key, int limit, Duration window);
}
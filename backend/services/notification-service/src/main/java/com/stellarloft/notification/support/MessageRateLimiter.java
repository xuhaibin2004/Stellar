package com.stellarloft.notification.support;

/**
 * 私信频控（单机内存 / 多实例 Redis 双实现）。
 */
public interface MessageRateLimiter {

    /**
     * 原子「检查 + 占位」；超限抛 429/30002「发送太频繁，请稍后再试」。
     */
    void tryAcquire(Long userId);
}

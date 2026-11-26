package com.stellarloft.content.support;

/**
 * 评论频控：同一用户 1 分钟内最多 5 条。
 *
 * <p>接口抽象用于单机内存 / 多实例 Redis 双实现。
 */
public interface CommentRateLimiter {

    /** 原子「检查 + 占位」；超限抛 429/30002 */
    void tryAcquire(Long userId);
}

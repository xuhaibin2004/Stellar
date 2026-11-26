package com.stellarloft.governance.support;

/**
 * 举报频控：同一用户 1 小时内最多 20 条。
 *
 * <p>接口抽象用于单机内存 / 多实例 Redis 双实现，与评论 / 上传 / 登录限流同一套写法。
 */
public interface ReportRateLimiter {

    /** 原子「检查 + 占位」；超限抛 429/30002 */
    void tryAcquire(Long userId);
}

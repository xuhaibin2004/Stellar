package com.stellarloft.governance.support;

/**
 * 申诉频控：同一用户 1 分钟内最多 2 次、24 小时内最多 5 次。
 *
 * <p>接口抽象用于单机内存 / 多实例 Redis 双实现，与举报 / 评论 / 上传限流同一套写法。
 *
 * <p>与 identity 侧「封禁凭证核验限流」是两层不同的闸：identity 防的是「猜密码」，
 * 本层防的是「凭证正确后反复成功提交申诉」。
 */
public interface AppealRateLimiter {

    /** 原子「检查 + 占位」：单用户 1 分钟 ≤2 且 24 小时 ≤5；超限抛 429/30002 */
    void tryAcquire(Long userId);
}

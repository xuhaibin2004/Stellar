package com.stellarloft.content.support;

import com.stellarloft.common.api.BizException;

/**
 * 内容图片上传频控：同一用户 1 分钟最多 10 张（单机内存 / 多实例 Redis 双实现）。
 */
public interface UploadRateLimiter {

    /** 原子「检查 + 占位」；超过窗口内上传上限时抛出 BizException(30002) */
    void tryAcquire(Long userId);
}

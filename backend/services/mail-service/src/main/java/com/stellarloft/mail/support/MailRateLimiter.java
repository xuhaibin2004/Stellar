package com.stellarloft.mail.support;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * 邮件入队频控：普通/摘要邮件共用一个小时桶，测试邮件额外叠加分钟桶。
 */
public interface MailRateLimiter {

    record Dimension(String bucket, int limit, Duration window) {
        public Dimension {
            if (bucket == null || bucket.isBlank()) {
                throw new IllegalArgumentException("邮件限流 bucket 不能为空");
            }
            Objects.requireNonNull(window, "邮件限流窗口不能为 null");
        }
    }

    /** 原子「检查 + 占位」；超限返回 false */
    boolean tryAcquire(Long userId, String bucket, int limit, Duration window);

    /** 多桶原子占位；任一超限返回 false 且不污染任何桶 */
    boolean tryAcquireAll(Long userId, List<Dimension> dimensions);
}

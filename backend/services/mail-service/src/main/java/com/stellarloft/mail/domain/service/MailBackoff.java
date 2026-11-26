package com.stellarloft.mail.domain.service;

import java.time.Duration;
import java.util.List;

/**
 * 重试退避：第 1 次失败等 1 分钟，第 2 次 5 分钟，第 3 次 15 分钟，第 4 次 1 小时，第 5 次 6 小时。
 *
 * <p>超过 5 次直接标 FAILED，不再退避（也不无限重试）。
 * 入参是「已经失败的次数」（从 1 开始），不是剩余次数。
 */
public final class MailBackoff {

    private static final List<Duration> DELAYS = List.of(
            Duration.ofMinutes(1),
            Duration.ofMinutes(5),
            Duration.ofMinutes(15),
            Duration.ofHours(1),
            Duration.ofHours(6));

    /**
     * 第 attempts 次失败后的等待时长。
     *
     * <p>越界收敛到两端：0 / 负数按 1 次算，超过 5 按第 5 次算。
     */
    public static Duration afterAttempt(int attempts) {
        int index = Math.min(Math.max(attempts, 1), DELAYS.size()) - 1;
        return DELAYS.get(index);
    }

    private MailBackoff() {
    }
}
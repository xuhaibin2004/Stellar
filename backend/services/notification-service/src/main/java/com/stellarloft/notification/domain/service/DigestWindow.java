package com.stellarloft.notification.domain.service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * 摘要的名义窗口：结束时间截断到小时，开始时间 = 结束 - 24h / 7d。
 * 实际窗口起点还要与「上一份摘要的 periodEnd」取较大值，见 Service。
 */
public record DigestWindow(DigestFrequency frequency, LocalDateTime start, LocalDateTime end) {

    /** 全项目统一的业务时区（与 Jackson / 统计 / 查看去重一致） */
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    public static DigestWindow nominal(DigestFrequency frequency, LocalDateTime now) {
        LocalDateTime end = now.truncatedTo(ChronoUnit.HOURS);
        return new DigestWindow(frequency, end.minusHours(frequency.hours()), end);
    }
}
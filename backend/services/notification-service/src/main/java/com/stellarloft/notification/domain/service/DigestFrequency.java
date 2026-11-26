package com.stellarloft.notification.domain.service;

/** 摘要频率：DAILY = 最近 24 小时；WEEKLY = 最近 7 天。 */
public enum DigestFrequency {
    DAILY(24),
    WEEKLY(24 * 7);

    private final int hours;

    DigestFrequency(int hours) {
        this.hours = hours;
    }

    public int hours() {
        return hours;
    }

    /** 宽松解析：null / 未知值回退 DAILY（调度器不因脏数据中断） */
    public static DigestFrequency parse(String value) {
        return WEEKLY.name().equalsIgnoreCase(value) ? WEEKLY : DAILY;
    }
}
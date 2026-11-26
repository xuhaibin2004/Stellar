package com.stellarloft.mail.domain.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 邮件免打扰窗口纯函数（无状态、不碰库、不碰时钟）。
 *
 * <p>窗口是 {@code [start, end)}：start 时刻算窗口内，end 时刻算窗口外。
 * 支持跨午夜（22:00–08:00 是最常见配置）；{@code start == end} 不是有效窗口，
 * 由上层（偏好保存）校验为 400/10001，这里只是防御性返回 false / 抛异常。
 *
 * <p>时区由注入的 {@link java.time.Clock} 统一为 {@code stellar.mail.zone-id}（默认
 * Asia/Shanghai），本纯函数只比较本地时间，不引入 ZoneId 参数。时间比较保留秒 / 纳秒；
 * UI 只发 HH:mm、DB TIME 默认秒为 0，生产路径不会出现半分钟边界。
 */
public final class MailQuietHours {

    public static final LocalTime DEFAULT_START = LocalTime.of(22, 0);
    public static final LocalTime DEFAULT_END = LocalTime.of(8, 0);

    private MailQuietHours() {
    }

    /** 判断 now 是否落在 [start, end) 窗口内；支持跨午夜；start == end 视为无效窗口。 */
    public static boolean isQuiet(LocalTime now, LocalTime start, LocalTime end) {
        if (now == null || start == null || end == null || start.equals(end)) {
            return false;
        }
        if (start.isBefore(end)) {
            return !now.isBefore(start) && now.isBefore(end);
        }
        // 跨午夜：22:00–08:00 = [22:00, 24:00) ∪ [00:00, 08:00)
        return !now.isBefore(start) || now.isBefore(end);
    }

    /** 当前处于窗口内时，返回窗口结束的 LocalDateTime（可能跨到次日）。 */
    public static LocalDateTime nextEnd(LocalDateTime now, LocalTime start, LocalTime end) {
        if (now == null || start == null || end == null || start.equals(end)) {
            throw new IllegalArgumentException("免打扰开始与结束时间不能相同");
        }
        LocalDateTime todayEnd = now.toLocalDate().atTime(end);
        if (start.isBefore(end)) {
            if (now.toLocalTime().isBefore(start) || !now.toLocalTime().isBefore(end)) {
                throw new IllegalStateException("当前不在免打扰窗口");
            }
            return todayEnd;
        }
        if (!now.toLocalTime().isBefore(start)) {
            return todayEnd.plusDays(1);
        }
        if (now.toLocalTime().isBefore(end)) {
            return todayEnd;
        }
        throw new IllegalStateException("当前不在免打扰窗口");
    }
}
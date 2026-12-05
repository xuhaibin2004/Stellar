package com.stellarloft.common.api.stats;

/**
 * 单日计数：跨域统计契约里的趋势元素（{@code date} + 当日计数）。
 *
 * <p>{@code date} 用 ISO-8601 字符串（{@code yyyy-MM-dd}）而不是 {@code LocalDate}：
 * 契约模块零框架依赖，字符串是唯一不依赖调用方 Jackson 配置的日期表示，
 * 上游补零时也只需要 {@code LocalDate.parse}。
 *
 * @param date  日期（{@code yyyy-MM-dd}）
 * @param count 当日计数（缺失日不下发，上游按连续日期补 0）
 */
public record DailyCount(String date, int count) {
}

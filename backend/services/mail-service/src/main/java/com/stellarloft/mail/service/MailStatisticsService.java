package com.stellarloft.mail.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.stats.DailyCount;
import com.stellarloft.common.api.stats.MailStatsSnapshot;
import com.stellarloft.mail.map.MailStatisticsMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * mail 域统计快照装配（{@code GET /internal/statistics/mail}）。
 *
 * <p>垂直拆分后，运营看板的邮件维度由本域自己算完再下发，治理域不再直查
 * {@code t_email_outbox} / {@code t_email_suppression}。
 *
 * <p>补零仍然留在治理域：这里下发的两个分布 Map 是<b>库内字面量原样</b>，
 * 只有真实存在状态 / 类别的行。理由是补零要引用 {@code MailStatusRef} /
 * {@code MailCategoryRef} 常量，而这对契约的稳定责任在消费方（治理域），
 * 在这边复制一份枚举只会制造第二个真相。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailStatisticsService {

    /** 趋势窗口上限（与治理域对外契约 {@code days ≤ 90} 一致） */
    public static final int MAX_TREND_DAYS = 90;

    /** 近 7 天窗口的跨度（含今天） */
    private static final int WINDOW_DAYS = 7;

    private final MailStatisticsMapper statisticsMapper;

    /**
     * 生成统计快照。
     *
     * @param today     业务日期（调用方时区下「今天」），用于推导近 7 天窗口
     * @param trendDays 趋势天数；{@code 0} 表示本次不需要趋势（不查库，返回空列表）
     */
    @Transactional(readOnly = true)
    public MailStatsSnapshot snapshot(LocalDate today, int trendDays) {
        if (today == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "today 不能为空");
        }
        LocalDate windowStart = today.minusDays(WINDOW_DAYS - 1L);

        Map<String, Object> window = statisticsMapper.outboxWindow(windowStart);
        List<DailyCount> emailsSentTrend = trendDays <= 0
                ? List.of()
                : toDaily(statisticsMapper.trendEmailsSent(trendStart(today, trendDays)));

        return new MailStatsSnapshot(
                intOf(window, "sent"),
                intOf(window, "failed"),
                intOf(window, "skipped"),
                toInt(statisticsMapper.hardBounceCount()),
                toInt(statisticsMapper.suppressionCount()),
                statisticsMapper.avgAttemptsSent(),
                distribution(statisticsMapper.outboxStatusCounts(), "status"),
                distribution(statisticsMapper.outboxCategoryCounts(), "category"),
                emailsSentTrend);
    }

    private static LocalDate trendStart(LocalDate today, int trendDays) {
        if (trendDays < 1 || trendDays > MAX_TREND_DAYS) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "trendDays 须为 1-" + MAX_TREND_DAYS);
        }
        return today.minusDays(trendDays - 1L);
    }

    /** GROUP BY 行 → 分布 Map（键保留库内字面量，重复键合并而不是覆盖） */
    private static Map<String, Integer> distribution(List<Map<String, Object>> rows, String keyColumn) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Object key = value(row, keyColumn);
            if (key == null) {
                continue;
            }
            counts.merge(String.valueOf(key), intOf(row, "c"), Integer::sum);
        }
        return counts;
    }

    // ===== 内部辅助（MySQL 原样别名 / H2 DATABASE_TO_LOWER 折小写，两种都要吃） =====

    private static Object value(Map<String, Object> row, String key) {
        if (row == null) {
            return null;
        }
        if (row.containsKey(key)) {
            return row.get(key);
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static int intOf(Map<String, Object> row, String key) {
        return toInt(value(row, key));
    }

    private static int toInt(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static List<DailyCount> toDaily(List<Map<String, Object>> rows) {
        List<DailyCount> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            result.add(new DailyCount(isoDate(value(row, "d")), intOf(row, "c")));
        }
        return result;
    }

    /** {@code DATE()} 列在不同驱动下可能是 {@code java.sql.Date} / {@code LocalDate} / {@code Timestamp}，统一取前 10 位 */
    private static String isoDate(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof LocalDate localDate) {
            return localDate.toString();
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate().toString();
        }
        String text = String.valueOf(value);
        return text.length() > 10 ? text.substring(0, 10) : text;
    }
}

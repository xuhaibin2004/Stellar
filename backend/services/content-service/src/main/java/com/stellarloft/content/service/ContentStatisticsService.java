package com.stellarloft.content.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.stats.ContentStatsSnapshot;
import com.stellarloft.common.api.stats.DailyCount;
import com.stellarloft.content.map.ContentStatisticsMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * content 域统计快照装配（{@code GET /internal/statistics/content}）。
 *
 * <p>垂直拆分后，运营看板的 content 维度由本域自己算完再下发，治理域不再直查
 * 14 张 content 表。本类只做「Map 行 → 类型化快照」的搬运：口径全部沉在
 * {@link ContentStatisticsMapper}，补零 / 比率 / 衍生指标留在治理域。
 *
 * <p><b>为什么把「今天」交给调用方</b>：看板一次要聚合三个域，各域各用本机时钟会让
 * 同一份响应里的「近 7 天」互相错一天，所以由治理域传入业务日期。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentStatisticsService {

    /** 趋势窗口上限（与治理域对外契约 {@code days ≤ 90} 一致，超限直接拒，不让慢查询进库） */
    public static final int MAX_TREND_DAYS = 90;

    /** 近 7 天窗口的跨度（含今天） */
    private static final int WINDOW_DAYS = 7;

    private final ContentStatisticsMapper statisticsMapper;

    /**
     * 生成统计快照。
     *
     * @param today     业务日期（调用方时区下「今天」），用于推导近 7 天窗口
     * @param trendDays 趋势天数；{@code 0} 表示本次不需要趋势（不查库，返回空列表）
     */
    @Transactional(readOnly = true)
    public ContentStatsSnapshot snapshot(LocalDate today, int trendDays) {
        if (today == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "today 不能为空");
        }
        LocalDate windowStart = today.minusDays(WINDOW_DAYS - 1L);

        Map<String, Object> totalsRow = statisticsMapper.totals();
        ContentStatsSnapshot.Totals totals = new ContentStatsSnapshot.Totals(
                intOf(totalsRow, "posts"),
                intOf(totalsRow, "questions"),
                intOf(totalsRow, "answers"),
                intOf(totalsRow, "comments"),
                intOf(totalsRow, "pending_reviews"));

        Map<String, Object> qaRow = statisticsMapper.qaSummary();
        ContentStatsSnapshot.Qa qa = new ContentStatsSnapshot.Qa(
                intOf(qaRow, "total"),
                intOf(qaRow, "answered"),
                intOf(qaRow, "solved"),
                intOf(qaRow, "answer_total"),
                statisticsMapper.avgFirstAnswerMinutes());

        Map<String, Object> engagementRow = statisticsMapper.engagementTotals();
        ContentStatsSnapshot.Engagement engagement = new ContentStatsSnapshot.Engagement(
                intOf(engagementRow, "answer_votes"),
                intOf(engagementRow, "question_comment_votes"),
                intOf(engagementRow, "post_comment_votes"),
                intOf(engagementRow, "answer_comment_votes"),
                toInt(statisticsMapper.votesWindow7d(windowStart)),
                intOf(engagementRow, "likes"),
                toInt(statisticsMapper.likesWindow7d(windowStart)),
                intOf(engagementRow, "favorites"),
                toInt(statisticsMapper.favoritesWindow7d(windowStart)));

        ContentStatsSnapshot.Trend trend = trendDays <= 0
                ? emptyTrend()
                : loadTrend(today, trendDays);

        return new ContentStatsSnapshot(totals, qa, engagement, trend);
    }

    private ContentStatsSnapshot.Trend loadTrend(LocalDate today, int trendDays) {
        if (trendDays > MAX_TREND_DAYS) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "trendDays 须为 1-" + MAX_TREND_DAYS);
        }
        LocalDate from = today.minusDays(trendDays - 1L);
        return new ContentStatsSnapshot.Trend(
                toDaily(statisticsMapper.trendPosts(from)),
                toDaily(statisticsMapper.trendQuestions(from)),
                toDaily(statisticsMapper.trendAnswers(from)),
                toDaily(statisticsMapper.trendComments(from)),
                toDaily(statisticsMapper.trendVisitors(from)),
                toDaily(statisticsMapper.trendActiveUsers(from)),
                toDaily(statisticsMapper.trendVotes(from)));
    }

    private static ContentStatsSnapshot.Trend emptyTrend() {
        List<DailyCount> empty = List.of();
        return new ContentStatsSnapshot.Trend(empty, empty, empty, empty, empty, empty, empty);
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

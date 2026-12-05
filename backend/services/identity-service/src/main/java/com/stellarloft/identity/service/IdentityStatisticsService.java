package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.stats.DailyCount;
import com.stellarloft.common.api.stats.IdentityStatsSnapshot;
import com.stellarloft.identity.api.ExportStatus;
import com.stellarloft.identity.map.IdentityStatisticsMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * identity 域统计快照装配（{@code GET /internal/statistics/identity}）。
 *
 * <p>垂直拆分后，运营看板的 identity 维度由本域自己算完再下发，治理域不再直查
 * {@code t_user} / {@code t_account_token} / {@code t_account_export}。
 *
 * <p><b>为什么把「今天」交给调用方</b>：看板一次要聚合三个域，如果各域各用本机时钟，
 * 时区 / 时钟偏差会让同一份响应里的「近 7 天」互相错一天。所以由治理域传入业务日期
 * {@code today}，本域只按它推导窗口。
 *
 * <p>只做「原样聚合」：不补零、不算比率、不做业务衍生——那些是治理域组装对外契约的职责，
 * 放在这里会让两个服务对同一口径各写一遍。本类只负责把 {@code Map} 行转成类型化快照。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdentityStatisticsService {

    /** 趋势窗口上限（与治理域对外契约 {@code days ≤ 90} 一致，超限直接拒，不让慢查询进库） */
    public static final int MAX_TREND_DAYS = 90;

    /** 近 7 天窗口的跨度（含今天） */
    private static final int WINDOW_DAYS = 7;

    /** 导出任务的合法状态；总数只对这四个求和，未知状态不计入（与看板剔除口径一致） */
    private static final Set<String> KNOWN_EXPORT_STATUSES = Set.of(
            ExportStatus.PENDING, ExportStatus.RUNNING, ExportStatus.COMPLETED, ExportStatus.FAILED);

    private final IdentityStatisticsMapper statisticsMapper;

    /**
     * 生成统计快照。
     *
     * @param today     业务日期（调用方时区下「今天」），用于推导近 7 天窗口
     * @param trendDays 趋势天数；{@code 0} 表示本次不需要趋势（不查库，返回空列表）
     */
    @Transactional(readOnly = true)
    public IdentityStatsSnapshot snapshot(LocalDate today, int trendDays) {
        LocalDate windowStart = requireToday(today).minusDays(WINDOW_DAYS - 1L);

        Map<String, Object> counters = statisticsMapper.userCounters();
        IdentityStatsSnapshot.Users users = new IdentityStatsSnapshot.Users(
                intOf(counters, "users_total"),
                intOf(counters, "users_deleted"),
                intOf(counters, "banned_users"),
                intOf(counters, "muted_users"),
                intOf(counters, "two_factor_enabled"),
                intOf(counters, "email_verified"));

        Map<String, Integer> exportStatusCounts = new LinkedHashMap<>();
        for (Map<String, Object> row : statisticsMapper.exportStatusCounts()) {
            String status = String.valueOf(value(row, "status"));
            exportStatusCounts.merge(status, intOf(row, "c"), Integer::sum);
        }

        IdentityStatsSnapshot.Lifecycle lifecycle = new IdentityStatsSnapshot.Lifecycle(
                toInt(statisticsMapper.pendingDeletionCount()),
                knownExportTotal(exportStatusCounts),
                exportStatusCounts,
                toInt(statisticsMapper.exportWindow7d(windowStart)));

        List<DailyCount> newUsersTrend = trendDays <= 0
                ? List.of()
                : toDaily(statisticsMapper.trendNewUsers(requireTrendStart(today, trendDays)));

        return new IdentityStatsSnapshot(users, lifecycle, newUsersTrend);
    }

    /**
     * 导出总数只统计四态，与 governance 看板口径严格对齐。
     *
     * <p>看板侧（{@code StatisticsServiceImpl#exportStatusCounts}）会剔除未知 status 的脏行并打 warn；
     * 如果这里对「全部 status」求和，一旦库里出现非法状态，{@code exportsTotal} 就会大于四态之和，
     * 运营看到的总数与分项永久对不上。宁可总数也少算那几行脏数据，也不让两个数打架。
     */
    private static int knownExportTotal(Map<String, Integer> statusCounts) {
        return statusCounts.entrySet().stream()
                .filter(entry -> KNOWN_EXPORT_STATUSES.contains(entry.getKey().toUpperCase(Locale.ROOT)))
                .mapToInt(Map.Entry::getValue)
                .sum();
    }

    static LocalDate requireToday(LocalDate today) {        if (today == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "today 不能为空");
        }
        return today;
    }

    static LocalDate requireTrendStart(LocalDate today, int trendDays) {
        if (trendDays < 1 || trendDays > MAX_TREND_DAYS) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "trendDays 须为 1-" + MAX_TREND_DAYS);
        }
        return today.minusDays(trendDays - 1L);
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

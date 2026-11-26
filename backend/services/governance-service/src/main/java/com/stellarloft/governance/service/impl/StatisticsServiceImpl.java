package com.stellarloft.governance.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.identity.api.ExportStatus;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.mail.api.MailStatusRef;
import com.stellarloft.governance.vo.AccountStatsResponse;
import com.stellarloft.governance.vo.DailyMetricResponse;
import com.stellarloft.governance.vo.EngagementStatsResponse;
import com.stellarloft.governance.vo.MailStatsResponse;
import com.stellarloft.governance.vo.ModerationStatsResponse;
import com.stellarloft.governance.vo.OverviewResponse;
import com.stellarloft.governance.vo.QaStatsResponse;
import com.stellarloft.governance.map.StatisticsMapper;
import com.stellarloft.governance.service.StatisticsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 统计服务实现：只读聚合的 Java 侧组装（连续日期补 0、比率归一、Long → int 收敛）。
 *
 * <p>新增三个运营看板维度（第二十五轮）：邮件投递 / 账号生命周期 / 互动。
 * 补零纪律：GROUP BY 行转 Map 后必须按枚举常量补零（状态五类 / 类别七类 / 导出四类），前端契约才稳定；
 * null 语义贯通：SQL null → Java null → JSON null（成功率 / 验证率 / 平均尝试次数分母为 0 时不许转 0）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StatisticsServiceImpl implements StatisticsService {

    /** 趋势天数上限 */
    public static final int MAX_TREND_DAYS = 90;

    /** 默认趋势天数 */
    public static final int DEFAULT_TREND_DAYS = 30;

    /** 与业务一致的时区（按日去重、日期序列都用上海时区） */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /*
     * 缓存策略：运营看板一次打开要打 7 个接口，每个都是全表聚合。
     * 概览/问答/审核这类「几秒内不会变」的给 1 分钟；趋势要跑 9 条按日聚合给 5 分钟；
     * 邮件/账号/互动看板同理给 2 分钟。看板本来就是「看一眼大致水位」，
     * 分钟级陈旧度完全可以接受，而缓存失效后重新聚合也就几百毫秒。
     */
    private static final String CACHE_KEY_OVERVIEW = "stats:overview";
    private static final Duration CACHE_TTL_OVERVIEW = Duration.ofMinutes(1);
    private static final String CACHE_KEY_TREND = "stats:trend:";
    private static final Duration CACHE_TTL_TREND = Duration.ofMinutes(5);
    private static final String CACHE_KEY_QA = "stats:qa";
    private static final Duration CACHE_TTL_QA = Duration.ofMinutes(2);
    private static final String CACHE_KEY_MODERATION = "stats:moderation";
    private static final Duration CACHE_TTL_MODERATION = Duration.ofMinutes(1);
    private static final String CACHE_KEY_MAIL = "stats:mail";
    private static final Duration CACHE_TTL_MAIL = Duration.ofMinutes(2);
    private static final String CACHE_KEY_ACCOUNT = "stats:account";
    private static final Duration CACHE_TTL_ACCOUNT = Duration.ofMinutes(2);
    private static final String CACHE_KEY_ENGAGEMENT = "stats:engagement";
    private static final Duration CACHE_TTL_ENGAGEMENT = Duration.ofMinutes(2);

    private final StatisticsMapper statisticsMapper;
    private final JsonCache cache;

    @Override
    public OverviewResponse overview() {
        return cached(CACHE_KEY_OVERVIEW, CACHE_TTL_OVERVIEW, OverviewResponse.class, this::computeOverview);
    }

    private OverviewResponse computeOverview() {
        Map<String, Object> row = statisticsMapper.overview();
        return new OverviewResponse(
                toInt(row.get("users")),
                toInt(row.get("posts")),
                toInt(row.get("questions")),
                toInt(row.get("answers")),
                toInt(row.get("comments")),
                toInt(row.get("pendingReports")),
                toInt(row.get("pendingReviews")),
                toInt(row.get("bannedUsers")),
                toInt(row.get("mutedUsers")));
    }

    @Override
    public List<DailyMetricResponse> trend(int days) {
        if (days < 1 || days > MAX_TREND_DAYS) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "days 须为 1-90");
        }
        return cached(CACHE_KEY_TREND + days, CACHE_TTL_TREND, new TypeReference<List<DailyMetricResponse>>() {
        }, () -> computeTrend(days));
    }

    private List<DailyMetricResponse> computeTrend(int days) {
        LocalDate from = LocalDate.now(ZONE).minusDays(days - 1L);
        Map<LocalDate, Integer> newUsers = groupByDate(statisticsMapper.trendNewUsers(from));
        Map<LocalDate, Integer> posts = groupByDate(statisticsMapper.trendPosts(from));
        Map<LocalDate, Integer> questions = groupByDate(statisticsMapper.trendQuestions(from));
        Map<LocalDate, Integer> answers = groupByDate(statisticsMapper.trendAnswers(from));
        Map<LocalDate, Integer> comments = groupByDate(statisticsMapper.trendComments(from));
        Map<LocalDate, Integer> visitors = groupByDate(statisticsMapper.trendVisitors(from));
        Map<LocalDate, Integer> activeUsers = groupByDate(statisticsMapper.trendActiveUsers(from));
        Map<LocalDate, Integer> votes = groupByDate(statisticsMapper.trendVotes(from));
        Map<LocalDate, Integer> emailsSent = groupByDate(statisticsMapper.trendEmailsSent(from));

        // 缺失日期补 0，返回连续日期序列（覆盖全部九源，新增源某日无数据 → 0，不许缺行）
        List<DailyMetricResponse> result = new ArrayList<>(days);
        for (int offset = 0; offset < days; offset++) {
            LocalDate date = from.plusDays(offset);
            result.add(new DailyMetricResponse(
                    date.toString(),
                    newUsers.getOrDefault(date, 0),
                    posts.getOrDefault(date, 0),
                    questions.getOrDefault(date, 0),
                    answers.getOrDefault(date, 0),
                    comments.getOrDefault(date, 0),
                    visitors.getOrDefault(date, 0),
                    activeUsers.getOrDefault(date, 0),
                    votes.getOrDefault(date, 0),
                    emailsSent.getOrDefault(date, 0)));
        }
        return result;
    }

    @Override
    public QaStatsResponse qa() {
        return cached(CACHE_KEY_QA, CACHE_TTL_QA, QaStatsResponse.class, this::computeQa);
    }

    private QaStatsResponse computeQa() {
        Map<String, Object> row = statisticsMapper.qaSummary();
        int total = toInt(row.get("total"));
        int answered = toInt(row.get("answered"));
        int solved = toInt(row.get("solved"));
        int answerTotal = toInt(row.get("answerTotal"));
        return new QaStatsResponse(
                total,
                answered,
                solved,
                answerTotal,
                rate(answered, total),
                rate(solved, total),
                average(answerTotal, total),
                statisticsMapper.avgFirstAnswerMinutes());
    }

    @Override
    public ModerationStatsResponse moderation() {
        return cached(CACHE_KEY_MODERATION, CACHE_TTL_MODERATION, ModerationStatsResponse.class,
                this::computeModeration);
    }

    private ModerationStatsResponse computeModeration() {
        Map<String, Integer> distribution = statisticsMapper.reportDistribution().stream()
                .collect(Collectors.toMap(
                        row -> String.valueOf(row.get("status")),
                        row -> toInt(row.get("c"))));
        long total = distribution.values().stream().mapToLong(Integer::longValue).sum();
        return new ModerationStatsResponse(
                (int) total,
                distribution.getOrDefault("PENDING", 0),
                distribution.getOrDefault("ACCEPTED", 0),
                distribution.getOrDefault("REJECTED", 0),
                toInt(statisticsMapper.actionsSince(LocalDate.now(ZONE).minusDays(6L))),
                toInt(statisticsMapper.activeBans()),
                toInt(statisticsMapper.activeMutes()));
    }

    @Override
    public MailStatsResponse mailStats() {
        return cached(CACHE_KEY_MAIL, CACHE_TTL_MAIL, MailStatsResponse.class, this::computeMailStats);
    }

    private MailStatsResponse computeMailStats() {
        LocalDate from = LocalDate.now(ZONE).minusDays(6L);
        Map<String, Object> window = statisticsMapper.outboxWindow7d(from);
        int sentLast7d = toInt(window.get("sent"));
        int failedLast7d = toInt(window.get("failed"));
        int skippedLast7d = toInt(window.get("skipped"));
        return new MailStatsResponse(
                statusCounts(),
                sentLast7d,
                failedLast7d,
                skippedLast7d,
                rateOrNull(sentLast7d, sentLast7d + failedLast7d),
                toInt(statisticsMapper.hardBounceCount()),
                toInt(statisticsMapper.suppressionCount()),
                statisticsMapper.avgAttemptsSent(),
                categoryCounts());
    }

    @Override
    public AccountStatsResponse accountStats() {
        return cached(CACHE_KEY_ACCOUNT, CACHE_TTL_ACCOUNT, AccountStatsResponse.class, this::computeAccountStats);
    }

    private AccountStatsResponse computeAccountStats() {
        LocalDate from = LocalDate.now(ZONE).minusDays(6L);
        Map<String, Object> users = statisticsMapper.userLifecycleCounts();
        int usersTotal = toInt(users.get("usersTotal"));
        Map<String, Integer> exportsByStatus = exportStatusCounts();
        int exportsTotal = exportsByStatus.values().stream().mapToInt(Integer::intValue).sum();
        return new AccountStatsResponse(
                usersTotal,
                toInt(users.get("usersDeleted")),
                toInt(statisticsMapper.pendingDeletionCount()),
                exportsTotal,
                exportsByStatus,
                toInt(statisticsMapper.exportWindow7d(from)),
                toInt(users.get("twoFactorEnabled")),
                toInt(users.get("emailVerified")),
                rateOrNull(toInt(users.get("emailVerified")), usersTotal));
    }

    @Override
    public EngagementStatsResponse engagementStats() {
        return cached(CACHE_KEY_ENGAGEMENT, CACHE_TTL_ENGAGEMENT, EngagementStatsResponse.class,
                this::computeEngagementStats);
    }

    private EngagementStatsResponse computeEngagementStats() {
        LocalDate from = LocalDate.now(ZONE).minusDays(6L);
        Map<String, Object> totals = statisticsMapper.engagementTotals();
        int answerVotes = toInt(totals.get("answerVotes"));
        int questionCommentVotes = toInt(totals.get("questionCommentVotes"));
        int postCommentVotes = toInt(totals.get("postCommentVotes"));
        int answerCommentVotes = toInt(totals.get("answerCommentVotes"));
        return new EngagementStatsResponse(
                answerVotes,
                questionCommentVotes,
                postCommentVotes,
                answerCommentVotes,
                answerVotes + questionCommentVotes + postCommentVotes + answerCommentVotes,
                toInt(statisticsMapper.votesWindow7d(from)),
                toInt(totals.get("likes")),
                toInt(statisticsMapper.likesWindow7d(from)),
                toInt(totals.get("favorites")),
                toInt(statisticsMapper.favoritesWindow7d(from)));
    }

    // ===== 内部辅助 =====

    /**
     * 读缓存；未命中则执行 loader 并回填。
     *
     * <p>缓存故障一律降级为直查（{@link JsonCache} 内部已 fail-open），
     * 看板接口不能因为 Redis 抖动而报 500。
     */
    private <T> T cached(String key, Duration ttl, Class<T> type, Supplier<T> loader) {
        return cache.get(key, type).orElseGet(() -> {
            T value = loader.get();
            cache.put(key, value, ttl);
            return value;
        });
    }

    /** 集合类型重载（{@code PageResult} / {@code List} 这类泛型需要 TypeReference 保留泛型）。 */
    private <T> T cached(String key, Duration ttl, TypeReference<T> type, Supplier<T> loader) {
        return cache.get(key, type).orElseGet(() -> {
            T value = loader.get();
            cache.put(key, value, ttl);
            return value;
        });
    }

    /** outbox 五态分布：按 MailStatusRef 常量补零（键小写），未知状态剔除 */
    private Map<String, Integer> statusCounts() {
        Map<String, Integer> counts = zeroFilled(
                lower(MailStatusRef.PENDING), lower(MailStatusRef.SENDING), lower(MailStatusRef.SENT),
                lower(MailStatusRef.FAILED), lower(MailStatusRef.SKIPPED));
        for (Map<String, Object> row : statisticsMapper.outboxStatusCounts()) {
            String status = lower(String.valueOf(row.get("status")));
            if (!counts.containsKey(status)) {
                log.warn("outbox 未知投递状态，不计入看板: {}", row.get("status"));
                continue;
            }
            counts.put(status, toInt(row.get("c")));
        }
        return counts;
    }

    /** 发信结构：按 MailCategoryRef 七枚举名补零（键 = 枚举名大写），parse-null 脏值剔除并 log.warn */
    private Map<String, Integer> categoryCounts() {
        Map<String, Integer> counts = zeroFilled(Arrays.stream(MailCategoryRef.values())
                .map(Enum::name).toArray(String[]::new));
        for (Map<String, Object> row : statisticsMapper.outboxCategoryCounts()) {
            MailCategoryRef category = MailCategoryRef.parse(String.valueOf(row.get("category")));
            if (category == null) {
                log.warn("outbox 未知邮件类别，不计入看板: {}", row.get("category"));
                continue;
            }
            counts.put(category.name(), toInt(row.get("c")));
        }
        return counts;
    }

    /** 导出四态分布：按 ExportStatus 常量补零（键小写），未知状态剔除 */
    private Map<String, Integer> exportStatusCounts() {
        Map<String, Integer> counts = zeroFilled(
                lower(ExportStatus.PENDING), lower(ExportStatus.RUNNING),
                lower(ExportStatus.COMPLETED), lower(ExportStatus.FAILED));
        for (Map<String, Object> row : statisticsMapper.exportStatusCounts()) {
            String status = lower(String.valueOf(row.get("status")));
            if (!counts.containsKey(status)) {
                log.warn("导出任务未知状态，不计入看板: {}", row.get("status"));
                continue;
            }
            counts.put(status, toInt(row.get("c")));
        }
        return counts;
    }

    /** 枚举名 → 小写键（状态 / 导出键小写；类别键保持枚举名大写，见 categoryCounts） */
    private static String lower(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    /** 按给定键名建零值 Map（键序保持传入顺序，前端契约稳定） */
    private static Map<String, Integer> zeroFilled(String... names) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String name : names) {
            counts.put(name, 0);
        }
        return counts;
    }

    private static Map<LocalDate, Integer> groupByDate(List<Map<String, Object>> rows) {
        return rows.stream().collect(Collectors.toMap(
                row -> LocalDate.parse(String.valueOf(row.get("d"))),
                row -> toInt(row.get("c"))));
    }

    /** 比率（%）：分母为 0 → 0.0，保留一位小数 */
    private static Double rate(int numerator, int denominator) {
        if (denominator <= 0) {
            return 0.0;
        }
        return Math.round(numerator * 1000.0 / denominator) / 10.0;
    }

    /** 比率（%）：分母为 0 → null（成功 / 验证率口径；null 贯通到 JSON，前端显示「—」） */
    private static Double rateOrNull(int numerator, int denominator) {
        if (denominator <= 0) {
            return null;
        }
        return Math.round(numerator * 1000.0 / denominator) / 10.0;
    }

    /** 平均值（非百分比）：分母为 0 → 0.0，保留一位小数 */
    private static Double average(int numerator, int denominator) {
        if (denominator <= 0) {
            return 0.0;
        }
        return Math.round(numerator * 10.0 / denominator) / 10.0;
    }

    private static int toInt(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }
}
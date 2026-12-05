package com.stellarloft.governance.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.stats.ContentStatsSnapshot;
import com.stellarloft.common.api.stats.DailyCount;
import com.stellarloft.common.api.stats.IdentityStatsSnapshot;
import com.stellarloft.common.api.stats.MailStatsSnapshot;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.governance.client.StatisticsSnapshotFacade;
import com.stellarloft.governance.map.StatisticsMapper;
import com.stellarloft.governance.service.StatisticsService;
import com.stellarloft.governance.vo.AccountStatsResponse;
import com.stellarloft.governance.vo.DailyMetricResponse;
import com.stellarloft.governance.vo.EngagementStatsResponse;
import com.stellarloft.governance.vo.MailStatsResponse;
import com.stellarloft.governance.vo.ModerationStatsResponse;
import com.stellarloft.governance.vo.OverviewResponse;
import com.stellarloft.governance.vo.QaStatsResponse;
import com.stellarloft.identity.api.ExportStatus;
import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.mail.api.MailStatusRef;
import jakarta.annotation.PreDestroy;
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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 统计服务实现：三域快照的 Java 侧组装（连续日期补 0、比率归一、Long → int 收敛）。
 *
 * <p><b>垂直拆分后的数据来源</b>：治理域只查自己的 {@code t_report} / {@code t_moderation_log}；
 * 用户 / 内容 / 邮件三个维度经 {@link StatisticsSnapshotFacade} 从数据所有者服务取回。
 * 对外响应契约（{@link OverviewResponse} 等七个 VO）<b>一字未改</b>——前端零改动。
 *
 * <p>补零纪律：远端下发的是 GROUP BY 原始行，必须按枚举常量补零（状态五类 / 类别七类 / 导出四类），
 * 前端契约才稳定；null 语义贯通：SQL null → Java null → JSON null
 * （成功率 / 验证率 / 平均尝试次数分母为 0 时不许转 0）。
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

    /** 近 7 天窗口跨度（含今天） */
    private static final int WINDOW_DAYS = 7;

    /*
     * 缓存策略：运营看板一次打开要打 7 个接口，每个都要跨服务拉快照 + 全表聚合。
     * 概览/问答/审核这类「几秒内不会变」的给 1 分钟；趋势要给 5 分钟；
     * 邮件/账号/互动看板同理给 2 分钟。看板本来就是「看一眼大致水位」，
     * 分钟级陈旧度完全可以接受，而缓存失效后重新聚合也就几百毫秒（不含跨服务往返）。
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
    private final StatisticsSnapshotFacade snapshotFacade;
    private final JsonCache cache;

    /**
     * 跨服务统计聚合的并发执行器。
     *
     * <p>overview / trend 各要打 2–3 个下游，串行时一次看板刷新等于把 3 次 Feign 往返
     * 的耗时相加（读超时 5s 时最坏 15s）。这些调用是纯 IO 等待，并发能把墙钟时间压到
     * 单次最长耗时。
     *
     * <p>刻意不用 {@code ForkJoinPool.commonPool()}：它的并行度是 CPU 核数 - 1，
     * 2C 容器里只有 1 个线程，并发会退化回串行，还会污染其他 parallelStream。
     * 线程数固定 3（最大下游数），队列有界，满了直接拒绝——看板刷新失败好过任务堆积。
     */
    private final ExecutorService snapshotExecutor = new ThreadPoolExecutor(
            3, 3, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16),
            runnable -> {
                Thread thread = new Thread(runnable, "stats-snapshot");
                thread.setDaemon(true);
                return thread;
            },
            new ThreadPoolExecutor.AbortPolicy());

    @PreDestroy
    void shutdownSnapshotExecutor() {
        snapshotExecutor.shutdownNow();
    }

    @Override
    public OverviewResponse overview() {
        return cached(CACHE_KEY_OVERVIEW, CACHE_TTL_OVERVIEW, OverviewResponse.class, this::computeOverview);
    }

    private OverviewResponse computeOverview() {
        LocalDate today = LocalDate.now(ZONE);
        // 两个下游并发拉取：串行时一次看板刷新要等两次 Feign 往返相加
        CompletableFuture<IdentityStatsSnapshot> identityFuture =
                CompletableFuture.supplyAsync(() -> snapshotFacade.identity(today, 0), snapshotExecutor);
        CompletableFuture<ContentStatsSnapshot> contentFuture =
                CompletableFuture.supplyAsync(() -> snapshotFacade.content(today, 0), snapshotExecutor);
        IdentityStatsSnapshot identity = join(identityFuture, "identity");
        ContentStatsSnapshot content = join(contentFuture, "content");
        return new OverviewResponse(
                identity.users().total(),
                content.totals().posts(),
                content.totals().questions(),
                content.totals().answers(),
                content.totals().comments(),
                toInt(statisticsMapper.pendingReportCount()),
                content.totals().pendingReviews(),
                identity.users().banned(),
                identity.users().muted());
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
        LocalDate today = LocalDate.now(ZONE);
        LocalDate from = today.minusDays(days - 1L);

        // 三个域传同一个 today / trendDays：各域「近 7 天」与趋势窗口才不会因时钟 / 时区错位。
        // 并发拉取：3 个下游串行时最坏要等 15s，并发后等于单次最长耗时。
        CompletableFuture<ContentStatsSnapshot> contentFuture =
                CompletableFuture.supplyAsync(() -> snapshotFacade.content(today, days), snapshotExecutor);
        CompletableFuture<IdentityStatsSnapshot> identityFuture =
                CompletableFuture.supplyAsync(() -> snapshotFacade.identity(today, days), snapshotExecutor);
        CompletableFuture<MailStatsSnapshot> mailFuture =
                CompletableFuture.supplyAsync(() -> snapshotFacade.mail(today, days), snapshotExecutor);
        ContentStatsSnapshot content = join(contentFuture, "content");
        IdentityStatsSnapshot identity = join(identityFuture, "identity");
        MailStatsSnapshot mail = join(mailFuture, "mail");

        ContentStatsSnapshot.Trend trend = content.trend();
        Map<LocalDate, Integer> newUsers = groupByDate(identity.newUsersTrend());
        Map<LocalDate, Integer> posts = groupByDate(trend.posts());
        Map<LocalDate, Integer> questions = groupByDate(trend.questions());
        Map<LocalDate, Integer> answers = groupByDate(trend.answers());
        Map<LocalDate, Integer> comments = groupByDate(trend.comments());
        Map<LocalDate, Integer> visitors = groupByDate(trend.visitors());
        Map<LocalDate, Integer> activeUsers = groupByDate(trend.activeUsers());
        Map<LocalDate, Integer> votes = groupByDate(trend.votes());
        Map<LocalDate, Integer> emailsSent = groupByDate(mail.emailsSentTrend());

        // 缺失日期补 0，返回连续日期序列（覆盖全部九源，某日无数据 → 0，不许缺行）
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
        ContentStatsSnapshot.Qa qa = snapshotFacade.content(LocalDate.now(ZONE), 0).qa();
        int total = qa.total();
        int answered = qa.answered();
        int solved = qa.solved();
        int answerTotal = qa.answerTotal();
        return new QaStatsResponse(
                total,
                answered,
                solved,
                answerTotal,
                rate(answered, total),
                rate(solved, total),
                average(answerTotal, total),
                qa.avgFirstAnswerMinutes());
    }

    @Override
    public ModerationStatsResponse moderation() {
        return cached(CACHE_KEY_MODERATION, CACHE_TTL_MODERATION, ModerationStatsResponse.class,
                this::computeModeration);
    }

    private ModerationStatsResponse computeModeration() {
        LocalDate today = LocalDate.now(ZONE);
        Map<String, Integer> distribution = statisticsMapper.reportDistribution().stream()
                .collect(Collectors.toMap(
                        row -> String.valueOf(row.get("status")),
                        row -> toInt(row.get("c"))));
        long total = distribution.values().stream().mapToLong(Integer::longValue).sum();
        IdentityStatsSnapshot.Users users = snapshotFacade.identity(today, 0).users();
        return new ModerationStatsResponse(
                (int) total,
                distribution.getOrDefault("PENDING", 0),
                distribution.getOrDefault("ACCEPTED", 0),
                distribution.getOrDefault("REJECTED", 0),
                toInt(statisticsMapper.actionsSince(today.minusDays(WINDOW_DAYS - 1L))),
                users.banned(),
                users.muted());
    }

    @Override
    public MailStatsResponse mailStats() {
        return cached(CACHE_KEY_MAIL, CACHE_TTL_MAIL, MailStatsResponse.class, this::computeMailStats);
    }

    private MailStatsResponse computeMailStats() {
        MailStatsSnapshot mail = snapshotFacade.mail(LocalDate.now(ZONE), 0);
        int sentLast7d = mail.sentLast7d();
        int failedLast7d = mail.failedLast7d();
        return new MailStatsResponse(
                statusCounts(mail.outboxStatusCounts()),
                sentLast7d,
                failedLast7d,
                mail.skippedLast7d(),
                rateOrNull(sentLast7d, sentLast7d + failedLast7d),
                mail.hardBounce(),
                mail.suppression(),
                mail.avgAttemptsSent(),
                categoryCounts(mail.outboxCategoryCounts()));
    }

    @Override
    public AccountStatsResponse accountStats() {
        return cached(CACHE_KEY_ACCOUNT, CACHE_TTL_ACCOUNT, AccountStatsResponse.class, this::computeAccountStats);
    }

    private AccountStatsResponse computeAccountStats() {
        IdentityStatsSnapshot identity = snapshotFacade.identity(LocalDate.now(ZONE), 0);
        IdentityStatsSnapshot.Users users = identity.users();
        IdentityStatsSnapshot.Lifecycle lifecycle = identity.lifecycle();
        Map<String, Integer> exportsByStatus = exportStatusCounts(lifecycle.exportStatusCounts());
        return new AccountStatsResponse(
                users.total(),
                users.deleted(),
                lifecycle.pendingDeletions(),
                lifecycle.exportsTotal(),
                exportsByStatus,
                lifecycle.exportsLast7d(),
                users.twoFactorEnabled(),
                users.emailVerified(),
                rateOrNull(users.emailVerified(), users.total()));
    }

    @Override
    public EngagementStatsResponse engagementStats() {
        return cached(CACHE_KEY_ENGAGEMENT, CACHE_TTL_ENGAGEMENT, EngagementStatsResponse.class,
                this::computeEngagementStats);
    }

    private EngagementStatsResponse computeEngagementStats() {
        ContentStatsSnapshot.Engagement engagement = snapshotFacade.content(LocalDate.now(ZONE), 0).engagement();
        int answerVotes = engagement.answerVotes();
        int questionCommentVotes = engagement.questionCommentVotes();
        int postCommentVotes = engagement.postCommentVotes();
        int answerCommentVotes = engagement.answerCommentVotes();
        return new EngagementStatsResponse(
                answerVotes,
                questionCommentVotes,
                postCommentVotes,
                answerCommentVotes,
                answerVotes + questionCommentVotes + postCommentVotes + answerCommentVotes,
                engagement.votesLast7d(),
                engagement.likes(),
                engagement.likesLast7d(),
                engagement.favorites(),
                engagement.favoritesLast7d());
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
    private Map<String, Integer> statusCounts(Map<String, Integer> raw) {
        Map<String, Integer> counts = zeroFilled(
                lower(MailStatusRef.PENDING), lower(MailStatusRef.SENDING), lower(MailStatusRef.SENT),
                lower(MailStatusRef.FAILED), lower(MailStatusRef.SKIPPED));
        for (Map.Entry<String, Integer> entry : nullSafe(raw).entrySet()) {
            String status = lower(entry.getKey());
            if (!counts.containsKey(status)) {
                log.warn("outbox 未知投递状态，不计入看板: {}", entry.getKey());
                continue;
            }
            counts.put(status, entry.getValue());
        }
        return counts;
    }

    /** 发信结构：按 MailCategoryRef 七枚举名补零（键 = 枚举名大写），parse-null 脏值剔除并 log.warn */
    private Map<String, Integer> categoryCounts(Map<String, Integer> raw) {
        Map<String, Integer> counts = zeroFilled(Arrays.stream(MailCategoryRef.values())
                .map(Enum::name).toArray(String[]::new));
        for (Map.Entry<String, Integer> entry : nullSafe(raw).entrySet()) {
            MailCategoryRef category = MailCategoryRef.parse(entry.getKey());
            if (category == null) {
                log.warn("outbox 未知邮件类别，不计入看板: {}", entry.getKey());
                continue;
            }
            counts.put(category.name(), entry.getValue());
        }
        return counts;
    }

    /** 导出四态分布：按 ExportStatus 常量补零（键小写），未知状态剔除 */
    private Map<String, Integer> exportStatusCounts(Map<String, Integer> raw) {
        Map<String, Integer> counts = zeroFilled(
                lower(ExportStatus.PENDING), lower(ExportStatus.RUNNING),
                lower(ExportStatus.COMPLETED), lower(ExportStatus.FAILED));
        for (Map.Entry<String, Integer> entry : nullSafe(raw).entrySet()) {
            String status = lower(entry.getKey());
            if (!counts.containsKey(status)) {
                log.warn("导出任务未知状态，不计入看板: {}", entry.getKey());
                continue;
            }
            counts.put(status, entry.getValue());
        }
        return counts;
    }

    /**
     * 取并发结果并还原原始异常类型。
     *
     * <p>{@code CompletableFuture.join()} 会把下游异常包成 {@link CompletionException}，
     * 直接抛出去会让上层 {@code FeignStatisticsSnapshotFacade} 的降级判断失效
     * （它按 {@code FeignException} / {@code BizException} 分支决定报错还是兜底）。
     */
    private static <T> T join(CompletableFuture<T> future, String domain) {
        try {
            return future.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("统计快照聚合失败: domain=" + domain, cause);
        }
    }

    /** 远端 Map 理论上不会是 null，但契约不该假设对端实现——空 Map 语义与「全 0 分布」一致 */
    private static Map<String, Integer> nullSafe(Map<String, Integer> raw) {
        return raw == null ? Map.of() : raw;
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

    /** 远端趋势行 → 日期索引（{@code date} 为 ISO 字符串；空 / null 行直接跳过，不让一条脏数据打断整份看板） */
    private static Map<LocalDate, Integer> groupByDate(List<DailyCount> rows) {
        if (rows == null || rows.isEmpty()) {
            return Map.of();
        }
        return rows.stream()
                .filter(row -> row != null && row.date() != null && !row.date().isBlank())
                .collect(Collectors.toMap(
                        row -> LocalDate.parse(row.date()),
                        DailyCount::count,
                        Integer::sum));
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

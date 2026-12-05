package com.stellarloft.governance.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.stats.ContentStatsSnapshot;
import com.stellarloft.common.api.stats.DailyCount;
import com.stellarloft.common.api.stats.IdentityStatsSnapshot;
import com.stellarloft.common.api.stats.MailStatsSnapshot;
import com.stellarloft.common.cache.InMemoryCacheStore;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.governance.client.StatisticsSnapshotFacade;
import com.stellarloft.governance.map.StatisticsMapper;
import com.stellarloft.governance.vo.AccountStatsResponse;
import com.stellarloft.governance.vo.DailyMetricResponse;
import com.stellarloft.governance.vo.EngagementStatsResponse;
import com.stellarloft.governance.vo.MailStatsResponse;
import com.stellarloft.governance.vo.ModerationStatsResponse;
import com.stellarloft.governance.vo.OverviewResponse;
import com.stellarloft.governance.vo.QaStatsResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 统计服务组装回归（垂直拆分 Phase 4）。
 *
 * <p>这里守的是「对外契约 100% 兼容」：拆分只换了数据来源，七个 VO 的字段、补零规则、
 * null 语义、比率口径都必须原样保留。所以断言刻意写成「逐字段 + 键序」而不是只比大小。
 */
@ExtendWith(MockitoExtension.class)
class StatisticsServiceImplTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Mock
    private StatisticsMapper statisticsMapper;

    @Mock
    private StatisticsSnapshotFacade snapshotFacade;

    private StatisticsServiceImpl service;

    @BeforeEach
    void setUp() {
        JsonCache cache = new JsonCache(new ObjectMapper().findAndRegisterModules(), new InMemoryCacheStore());
        service = new StatisticsServiceImpl(statisticsMapper, snapshotFacade, cache);
    }

    @Test
    @DisplayName("总量卡片：用户/处罚来自 identity，内容量来自 content，举报数仍查本域 t_report")
    void overviewMergesThreeSources() {
        when(snapshotFacade.identity(any(), anyInt()))
                .thenReturn(identity(new IdentityStatsSnapshot.Users(120, 8, 5, 2, 30, 90), null, List.of()));
        when(snapshotFacade.content(any(), anyInt()))
                .thenReturn(content(new ContentStatsSnapshot.Totals(11, 22, 33, 44, 7)));
        when(statisticsMapper.pendingReportCount()).thenReturn(9L);

        OverviewResponse response = service.overview();

        assertThat(response.users()).isEqualTo(120);
        assertThat(response.posts()).isEqualTo(11);
        assertThat(response.questions()).isEqualTo(22);
        assertThat(response.answers()).isEqualTo(33);
        assertThat(response.comments()).isEqualTo(44);
        assertThat(response.pendingReports()).isEqualTo(9);
        assertThat(response.pendingReviews()).isEqualTo(7);
        assertThat(response.bannedUsers()).isEqualTo(5);
        assertThat(response.mutedUsers()).isEqualTo(2);
    }

    @Test
    @DisplayName("趋势：九个序列按连续日期补 0，缺日不跳行")
    void trendFillsMissingDaysWithZero() {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate yesterday = today.minusDays(1);
        String yesterdayText = yesterday.toString();

        when(snapshotFacade.identity(any(), anyInt())).thenReturn(identity(
                new IdentityStatsSnapshot.Users(1, 0, 0, 0, 0, 0), null,
                List.of(new DailyCount(yesterdayText, 4))));
        when(snapshotFacade.content(any(), anyInt())).thenReturn(content(
                new ContentStatsSnapshot.Totals(0, 0, 0, 0, 0),
                new ContentStatsSnapshot.Trend(
                        List.of(new DailyCount(yesterdayText, 1)),
                        List.of(),
                        List.of(new DailyCount(yesterdayText, 2)),
                        List.of(),
                        List.of(new DailyCount(yesterdayText, 30)),
                        List.of(new DailyCount(yesterdayText, 6)),
                        List.of(new DailyCount(yesterdayText, 4)))));
        when(snapshotFacade.mail(any(), anyInt())).thenReturn(mail(
                List.of(new DailyCount(yesterdayText, 3))));

        List<DailyMetricResponse> trend = service.trend(3);

        assertThat(trend).hasSize(3);
        assertThat(trend).extracting(DailyMetricResponse::date)
                .containsExactly(today.minusDays(2).toString(), yesterdayText, today.toString());

        DailyMetricResponse filled = trend.get(0);
        assertThat(filled.newUsers()).isZero();
        assertThat(filled.posts()).isZero();
        assertThat(filled.visitors()).isZero();
        assertThat(filled.emailsSent()).isZero();

        DailyMetricResponse populated = trend.get(1);
        assertThat(populated.newUsers()).isEqualTo(4);
        assertThat(populated.posts()).isEqualTo(1);
        assertThat(populated.questions()).isZero();
        assertThat(populated.answers()).isEqualTo(2);
        assertThat(populated.comments()).isZero();
        assertThat(populated.visitors()).isEqualTo(30);
        assertThat(populated.activeUsers()).isEqualTo(6);
        assertThat(populated.votes()).isEqualTo(4);
        assertThat(populated.emailsSent()).isEqualTo(3);

        assertThat(trend.get(2).newUsers()).isZero();
    }

    @Test
    @DisplayName("趋势：days 越界在拉远端之前就被拒")
    void trendRejectsOutOfRangeDaysWithoutRemoteCall() {
        assertThatThrownBy(() -> service.trend(0)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.trend(91)).isInstanceOf(BizException.class);
        verifyNoInteractions(snapshotFacade);
    }

    @Test
    @DisplayName("问答质量：比率与平均首答时长口径不变，无首答数据保持 null")
    void qaKeepsRatioAndNullAverage() {
        when(snapshotFacade.content(any(), anyInt())).thenReturn(content(
                new ContentStatsSnapshot.Totals(0, 0, 0, 0, 0),
                new ContentStatsSnapshot.Qa(40, 30, 10, 90, null)));

        QaStatsResponse response = service.qa();

        assertThat(response.total()).isEqualTo(40);
        assertThat(response.answered()).isEqualTo(30);
        assertThat(response.solved()).isEqualTo(10);
        assertThat(response.answerTotal()).isEqualTo(90);
        assertThat(response.answerRate()).isEqualTo(75.0);
        assertThat(response.solvedRate()).isEqualTo(25.0);
        assertThat(response.avgAnswersPerQuestion()).isEqualTo(2.3);
        assertThat(response.avgFirstAnswerMinutes()).isNull();
    }

    @Test
    @DisplayName("问答质量：问题总数为 0 时比率回落 0.0 而不是 null（原口径）")
    void qaZeroDenominatorFallsBackToZeroRate() {
        when(snapshotFacade.content(any(), anyInt())).thenReturn(content(
                new ContentStatsSnapshot.Totals(0, 0, 0, 0, 0),
                new ContentStatsSnapshot.Qa(0, 0, 0, 0, null)));

        QaStatsResponse response = service.qa();

        assertThat(response.answerRate()).isZero();
        assertThat(response.solvedRate()).isZero();
        assertThat(response.avgAnswersPerQuestion()).isZero();
    }

    @Test
    @DisplayName("治理数据：举报分布查本域，封禁/禁言来自 identity")
    void moderationUsesOwnReportsAndIdentityPunishments() {
        when(statisticsMapper.reportDistribution()).thenReturn(List.<Map<String, Object>>of(
                Map.of("status", "PENDING", "c", 4L),
                Map.of("status", "ACCEPTED", "c", 6L)));
        when(statisticsMapper.actionsSince(any())).thenReturn(12L);
        when(snapshotFacade.identity(any(), anyInt())).thenReturn(identity(
                new IdentityStatsSnapshot.Users(100, 3, 2, 1, 0, 0), null, List.of()));

        ModerationStatsResponse response = service.moderation();

        assertThat(response.reportsTotal()).isEqualTo(10);
        assertThat(response.pending()).isEqualTo(4);
        assertThat(response.accepted()).isEqualTo(6);
        assertThat(response.rejected()).isZero();
        assertThat(response.actionsLast7d()).isEqualTo(12);
        assertThat(response.activeBans()).isEqualTo(2);
        assertThat(response.activeMutes()).isEqualTo(1);
    }

    @Test
    @DisplayName("邮件看板：五态 / 七类补零，未知值剔除，成功率分母为 0 时 null")
    void mailZeroFillsStatusAndCategoryMaps() {
        when(snapshotFacade.mail(any(), anyInt())).thenReturn(new MailStatsSnapshot(
                8, 2, 1, 3, 5, 1.4,
                Map.of("SENT", 8, "FAILED", 2, "SKIPPED", 1, "WEIRD", 99),
                Map.of("COMMENT", 4, "SECURITY", 2, "NOT_A_CATEGORY", 7),
                List.of()));

        MailStatsResponse response = service.mailStats();

        assertThat(response.byStatus())
                .hasSize(5)
                .containsEntry("pending", 0)
                .containsEntry("sending", 0)
                .containsEntry("sent", 8)
                .containsEntry("failed", 2)
                .containsEntry("skipped", 1);
        assertThat(response.sentLast7d()).isEqualTo(8);
        assertThat(response.failedLast7d()).isEqualTo(2);
        assertThat(response.skippedLast7d()).isEqualTo(1);
        assertThat(response.successRate()).isEqualTo(80.0);
        assertThat(response.hardBounces()).isEqualTo(3);
        assertThat(response.suppressions()).isEqualTo(5);
        assertThat(response.avgAttemptsSent()).isEqualTo(1.4);
        assertThat(response.byCategory()).hasSize(7)
                .containsEntry("COMMENT", 4)
                .containsEntry("SECURITY", 2)
                .containsEntry("QA", 0)
                .doesNotContainKey("NOT_A_CATEGORY");
    }

    @Test
    @DisplayName("邮件看板：无投递时成功率是 null（前端显示「—」），不是 0")
    void mailSuccessRateIsNullWhenNothingSent() {
        when(snapshotFacade.mail(any(), anyInt())).thenReturn(new MailStatsSnapshot(
                0, 0, 0, 0, 0, null, Map.of(), Map.of(), List.of()));

        MailStatsResponse response = service.mailStats();

        assertThat(response.successRate()).isNull();
        assertThat(response.avgAttemptsSent()).isNull();
        assertThat(response.byStatus()).allSatisfy((key, value) -> assertThat(value).isZero());
    }

    @Test
    @DisplayName("账号看板：导出四态补零，usersTotal=0 时验证率为 null")
    void accountZeroFillsExportStatusesAndKeepsNullRate() {
        when(snapshotFacade.identity(any(), anyInt())).thenReturn(identity(
                new IdentityStatsSnapshot.Users(0, 0, 0, 0, 0, 0),
                new IdentityStatsSnapshot.Lifecycle(3, 5, Map.of("COMPLETED", 4, "BROKEN", 1), 2),
                List.of()));

        AccountStatsResponse response = service.accountStats();

        assertThat(response.usersTotal()).isZero();
        assertThat(response.pendingDeletions()).isEqualTo(3);
        assertThat(response.exportsTotal()).isEqualTo(5);
        assertThat(response.exportsByStatus())
                .hasSize(4)
                .containsEntry("pending", 0)
                .containsEntry("running", 0)
                .containsEntry("completed", 4)
                .containsEntry("failed", 0);
        assertThat(response.exportsLast7d()).isEqualTo(2);
        assertThat(response.emailVerifiedRate()).isNull();
    }

    @Test
    @DisplayName("互动看板：四类投票合计由 Java 侧求和，近 7 天原样透传")
    void engagementSumsVoteKinds() {
        when(snapshotFacade.content(any(), anyInt())).thenReturn(content(
                new ContentStatsSnapshot.Totals(0, 0, 0, 0, 0),
                new ContentStatsSnapshot.Engagement(3, 2, 1, 4, 6, 10, 5, 8, 2)));

        EngagementStatsResponse response = service.engagementStats();

        assertThat(response.answerVotes()).isEqualTo(3);
        assertThat(response.questionCommentVotes()).isEqualTo(2);
        assertThat(response.postCommentVotes()).isEqualTo(1);
        assertThat(response.answerCommentVotes()).isEqualTo(4);
        assertThat(response.votesTotal()).isEqualTo(10);
        assertThat(response.votesLast7d()).isEqualTo(6);
        assertThat(response.likes()).isEqualTo(10);
        assertThat(response.likesLast7d()).isEqualTo(5);
        assertThat(response.favorites()).isEqualTo(8);
        assertThat(response.favoritesLast7d()).isEqualTo(2);
    }

    @Test
    @DisplayName("远端统计不可用时 fail-closed：宁可报错，也不下发一份全 0 的假看板")
    void remoteFailureIsPropagatedInsteadOfFakeZeros() {
        when(snapshotFacade.identity(any(), anyInt()))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "身份服务统计不可用，请稍后重试"));

        assertThatThrownBy(() -> service.overview())
                .isInstanceOf(BizException.class)
                .hasMessageContaining("身份服务统计不可用");
        verify(statisticsMapper, never()).pendingReportCount();
    }

    // ===== 构造快照的辅助方法 =====

    private static IdentityStatsSnapshot identity(IdentityStatsSnapshot.Users users,
                                                  IdentityStatsSnapshot.Lifecycle lifecycle,
                                                  List<DailyCount> trend) {
        return new IdentityStatsSnapshot(users,
                lifecycle == null
                        ? new IdentityStatsSnapshot.Lifecycle(0, 0, Map.of(), 0)
                        : lifecycle,
                trend);
    }

    private static ContentStatsSnapshot content(ContentStatsSnapshot.Totals totals) {
        return content(totals, emptyTrend());
    }

    private static ContentStatsSnapshot content(ContentStatsSnapshot.Totals totals, ContentStatsSnapshot.Trend trend) {
        return new ContentStatsSnapshot(totals,
                new ContentStatsSnapshot.Qa(0, 0, 0, 0, null),
                new ContentStatsSnapshot.Engagement(0, 0, 0, 0, 0, 0, 0, 0, 0),
                trend);
    }

    private static ContentStatsSnapshot content(ContentStatsSnapshot.Totals totals, ContentStatsSnapshot.Qa qa) {
        return new ContentStatsSnapshot(totals, qa,
                new ContentStatsSnapshot.Engagement(0, 0, 0, 0, 0, 0, 0, 0, 0),
                emptyTrend());
    }

    private static ContentStatsSnapshot content(ContentStatsSnapshot.Totals totals,
                                                ContentStatsSnapshot.Engagement engagement) {
        return new ContentStatsSnapshot(totals,
                new ContentStatsSnapshot.Qa(0, 0, 0, 0, null), engagement, emptyTrend());
    }

    private static ContentStatsSnapshot.Trend emptyTrend() {
        List<DailyCount> empty = List.of();
        return new ContentStatsSnapshot.Trend(empty, empty, empty, empty, empty, empty, empty);
    }

    private static MailStatsSnapshot mail(List<DailyCount> trend) {
        return new MailStatsSnapshot(0, 0, 0, 0, 0, null, Map.of(), Map.of(), trend);
    }
}

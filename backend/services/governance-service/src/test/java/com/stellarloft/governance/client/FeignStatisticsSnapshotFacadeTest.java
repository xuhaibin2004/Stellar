package com.stellarloft.governance.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.stats.ContentStatsSnapshot;
import com.stellarloft.common.api.stats.DailyCount;
import com.stellarloft.common.api.stats.IdentityStatsSnapshot;
import com.stellarloft.common.api.stats.MailStatsSnapshot;
import feign.FeignException;
import feign.Request;
import feign.RetryableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 统计快照门面的失败语义回归。
 *
 * <p>守的是 Phase 4 最关键的一条：<b>远端出问题绝不下发「全 0 的假看板」</b>。
 * 看板上的 0 和「真的没数据」长得一模一样，静默降级会直接误导运营判断，
 * 所以四种异常（业务码非 0 / data 为空 / 响应为 null / HTTP 异常）都必须是显式错误。
 */
class FeignStatisticsSnapshotFacadeTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);

    private IdentityStatsFeignApi identityApi;
    private ContentStatsFeignApi contentApi;
    private MailStatsFeignApi mailApi;
    private FeignStatisticsSnapshotFacade facade;

    @BeforeEach
    void setUp() {
        identityApi = mock(IdentityStatsFeignApi.class);
        contentApi = mock(ContentStatsFeignApi.class);
        mailApi = mock(MailStatsFeignApi.class);
        facade = new FeignStatisticsSnapshotFacade(identityApi, contentApi, mailApi, new ObjectMapper());
    }

    @Test
    @DisplayName("正常返回透传，日期以 ISO 字符串下发、trendDays 原样上行")
    void passesSnapshotsThrough() {
        when(identityApi.snapshot("2026-11-25", 30)).thenReturn(ApiResponse.ok(new IdentityStatsSnapshot(
                new IdentityStatsSnapshot.Users(1, 0, 0, 0, 0, 0),
                new IdentityStatsSnapshot.Lifecycle(0, 0, Map.of(), 0),
                List.of(new DailyCount("2026-11-25", 1)))));
        when(contentApi.snapshot("2026-11-25", 0)).thenReturn(ApiResponse.ok(emptyContent()));
        when(mailApi.snapshot("2026-11-25", 0)).thenReturn(ApiResponse.ok(new MailStatsSnapshot(
                0, 0, 0, 0, 0, null, Map.of(), Map.of(), List.of())));

        assertThat(facade.identity(TODAY, 30).users().total()).isEqualTo(1);
        assertThat(facade.identity(TODAY, 30).newUsersTrend()).hasSize(1);
        assertThat(facade.content(TODAY, 0).totals().posts()).isZero();
        assertThat(facade.mail(TODAY, 0).sentLast7d()).isZero();
    }

    @Test
    @DisplayName("业务码非 0 原样上抛（不吞成 0）")
    void nonZeroCodeIsPropagated() {
        when(contentApi.snapshot("2026-11-25", 0)).thenReturn(ApiResponse.fail(
                ErrorCode.VALIDATION_FAILED.getCode(), ErrorCode.VALIDATION_FAILED.getMessage()));

        assertThatThrownBy(() -> facade.content(TODAY, 0))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("参数校验失败");
    }

    @Test
    @DisplayName("业务码 0 但 data 为空视为实现异常，明确报错")
    void emptyDataIsTreatedAsImplementationBug() {
        when(mailApi.snapshot("2026-11-25", 0)).thenReturn(ApiResponse.ok(null));

        assertThatThrownBy(() -> facade.mail(TODAY, 0))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("邮件服务统计快照为空");
    }

    @Test
    @DisplayName("响应体为 null（包装层异常）也报错")
    void nullResponseIsRejected() {
        when(identityApi.snapshot("2026-11-25", 0)).thenReturn(null);

        assertThatThrownBy(() -> facade.identity(TODAY, 0))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("身份服务返回空响应");
    }

    @Test
    @DisplayName("HTTP 5xx 被还原成内部错误，且不会把内部令牌问题透传成 401")
    void httpErrorIsRestoredAsInternalError() {
        when(identityApi.snapshot("2026-11-25", 0)).thenThrow(internalServerError());

        assertThatThrownBy(() -> facade.identity(TODAY, 0))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    @DisplayName("连接 / 读超时（status <= 0）降级为可读内部错误，不透传 Feign 原始信息")
    void timeoutWithoutHttpStatusBecomesReadableInternalError() {
        when(identityApi.snapshot("2026-11-25", 0)).thenThrow(readTimeout());

        assertThatThrownBy(() -> facade.identity(TODAY, 0))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("统计不可用")
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    private static FeignException internalServerError() {
        Request request = Request.create(Request.HttpMethod.GET,
                "http://stellar-identity/internal/statistics/identity", Map.of(), null,
                StandardCharsets.UTF_8, null);
        byte[] body = "{\"code\":50000,\"message\":\"服务器内部错误\"}".getBytes(StandardCharsets.UTF_8);
        return new FeignException.InternalServerError("boom", request, body, Map.of());
    }

    /** status = -1 是 OpenFeign 对「没拿到 HTTP 响应」的统一表示（连接失败 / 读超时） */
    private static RetryableException readTimeout() {
        Request request = Request.create(Request.HttpMethod.GET,
                "http://stellar-identity/internal/statistics/identity", Map.of(), null,
                StandardCharsets.UTF_8, null);
        return new RetryableException(-1, "Read timed out", Request.HttpMethod.GET, (Long) null, request);
    }

    private static ContentStatsSnapshot emptyContent() {
        List<DailyCount> empty = List.of();
        return new ContentStatsSnapshot(
                new ContentStatsSnapshot.Totals(0, 0, 0, 0, 0),
                new ContentStatsSnapshot.Qa(0, 0, 0, 0, null),
                new ContentStatsSnapshot.Engagement(0, 0, 0, 0, 0, 0, 0, 0, 0),
                new ContentStatsSnapshot.Trend(empty, empty, empty, empty, empty, empty, empty));
    }
}

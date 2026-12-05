package com.stellarloft.governance.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.stats.ContentStatsSnapshot;
import com.stellarloft.common.api.stats.IdentityStatsSnapshot;
import com.stellarloft.common.api.stats.MailStatsSnapshot;
import com.stellarloft.common.remote.RemoteErrors;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;

/**
 * {@link StatisticsSnapshotFacade} 的 Feign 实现。
 *
 * <p>三层失败都要能被管理员看见（fail-closed）：
 * <ul>
 *   <li>HTTP 层异常 → {@link RemoteErrors} 还原业务错误码（内部令牌不一致也会被翻译成
 *       50000，不会把管理员踢下线）；</li>
 *   <li>业务码非 0 → 原样上抛；</li>
 *   <li>业务码 0 但 {@code data} 为空 → 视为服务实现异常，明确报错而不是当成全 0。</li>
 * </ul>
 */
public class FeignStatisticsSnapshotFacade implements StatisticsSnapshotFacade {

    private static final Logger log = LoggerFactory.getLogger(FeignStatisticsSnapshotFacade.class);

    private final IdentityStatsFeignApi identityStatsFeignApi;
    private final ContentStatsFeignApi contentStatsFeignApi;
    private final MailStatsFeignApi mailStatsFeignApi;
    private final ObjectMapper objectMapper;

    public FeignStatisticsSnapshotFacade(IdentityStatsFeignApi identityStatsFeignApi,
                                         ContentStatsFeignApi contentStatsFeignApi,
                                         MailStatsFeignApi mailStatsFeignApi,
                                         ObjectMapper objectMapper) {
        this.identityStatsFeignApi = identityStatsFeignApi;
        this.contentStatsFeignApi = contentStatsFeignApi;
        this.mailStatsFeignApi = mailStatsFeignApi;
        this.objectMapper = objectMapper;
    }

    @Override
    public IdentityStatsSnapshot identity(LocalDate today, int trendDays) {
        String day = iso(today);
        return unwrap("身份服务", call(() -> identityStatsFeignApi.snapshot(day, trendDays), "身份服务"));
    }

    @Override
    public ContentStatsSnapshot content(LocalDate today, int trendDays) {
        String day = iso(today);
        return unwrap("内容服务", call(() -> contentStatsFeignApi.snapshot(day, trendDays), "内容服务"));
    }

    @Override
    public MailStatsSnapshot mail(LocalDate today, int trendDays) {
        String day = iso(today);
        return unwrap("邮件服务", call(() -> mailStatsFeignApi.snapshot(day, trendDays), "邮件服务"));
    }

    private static String iso(LocalDate today) {
        if (today == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "统计日期不能为空");
        }
        return today.toString();
    }

    private <T> ApiResponse<T> call(RemoteCall<ApiResponse<T>> call, String domain) {
        try {
            return call.execute();
        } catch (FeignException e) {
            throw translate(e, domain);
        }
    }

    private <T> T unwrap(String domain, ApiResponse<T> response) {
        if (response == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, domain + "返回空响应");
        }
        if (response.code() != ErrorCode.SUCCESS.getCode()) {
            throw new BizException(ErrorCode.of(response.code()), response.message());
        }
        T data = response.data();
        if (data == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, domain + "统计快照为空");
        }
        return data;
    }

    private BizException translate(FeignException e, String domain) {
        if (e.status() > 0) {
            return RemoteErrors.toBizException(e.status(), e.contentUTF8(), objectMapper);
        }
        log.warn("{}统计不可用: err={}", domain, e.getMessage());
        return new BizException(ErrorCode.INTERNAL_ERROR, domain + "统计不可用，请稍后重试");
    }

    @FunctionalInterface
    private interface RemoteCall<T> {
        T execute();
    }
}

package com.stellarloft.governance.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.remote.RemoteErrors;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.TargetFlagRequest;
import com.stellarloft.moderation.api.TargetRejectRequest;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Map;

/**
 * {@link ModerationTargetHandler} 通用远程 Feign 代理。
 *
 * <p>治理举报 / 处置 / 审核为严格状态流转，全部方法采用 fail-closed 策略：
 * 还原远端业务码（如 20004 / 20005 / 10001），远端不可用时上抛 500，确保调用方事务回滚。
 */
public class RemoteModerationTargetHandler implements ModerationTargetHandler {

    private static final Logger log = LoggerFactory.getLogger(RemoteModerationTargetHandler.class);

    private final String targetType;
    private final ModerationTargetFeignContract api;
    private final ObjectMapper objectMapper;
    private final String serviceLabel;

    public RemoteModerationTargetHandler(String targetType,
                                         ModerationTargetFeignContract api,
                                         ObjectMapper objectMapper,
                                         String serviceLabel) {
        this.targetType = targetType;
        this.api = api;
        this.objectMapper = objectMapper;
        this.serviceLabel = serviceLabel;
    }

    @Override
    public String targetType() {
        return targetType;
    }

    @Override
    public TargetSnapshot snapshot(Long targetId, Long reporterId) {
        return unwrap(call(() -> api.snapshot(targetType, targetId, reporterId)));
    }

    @Override
    public AdminTargetRef adminRef(Long targetId) {
        return unwrap(call(() -> api.adminRef(targetType, targetId)));
    }

    /** 批量后台引用（治理运营轮次新增）：单次 Feign RPC，缺失键 = 目标已不存在；fail-closed 由 call/unwrap 保证 */
    @Override
    public Map<Long, AdminTargetRef> adminRefs(Collection<Long> targetIds) {
        return unwrap(call(() -> api.adminRefs(targetType, targetIds)));
    }

    @Override
    public AdminTargetRef applyFlag(Long targetId, Flag flag, boolean value) {
        return unwrap(call(() -> api.applyFlag(targetType, targetId, new TargetFlagRequest(flag, value))));
    }

    @Override
    public void delete(Long targetId) {
        unwrap(call(() -> api.delete(targetType, targetId)));
    }

    @Override
    public ModerationQueuePage reviewPage(int page, int pageSize) {
        return unwrap(call(() -> api.reviewPage(targetType, page, pageSize)));
    }

    @Override
    public int countPendingReview() {
        Integer count = unwrap(call(() -> api.countPendingReview(targetType)));
        return count == null ? 0 : count;
    }

    @Override
    public AdminTargetRef approve(Long targetId) {
        return unwrap(call(() -> api.approve(targetType, targetId)));
    }

    @Override
    public AdminTargetRef reject(Long targetId, String note) {
        return unwrap(call(() -> api.reject(targetType, targetId, new TargetRejectRequest(note))));
    }

    private <T> ApiResponse<T> call(RemoteCall<ApiResponse<T>> remoteCall) {
        try {
            return remoteCall.execute();
        } catch (FeignException e) {
            throw translate(e);
        }
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, serviceLabel + "返回空响应");
        }
        if (response.code() != ErrorCode.SUCCESS.getCode()) {
            throw new BizException(ErrorCode.of(response.code()), response.message());
        }
        return response.data();
    }

    private BizException translate(FeignException e) {
        if (e.status() > 0) {
            return RemoteErrors.toBizException(e.status(), e.contentUTF8(), objectMapper);
        }
        log.warn("{}不可用: targetType={}, err={}", serviceLabel, targetType, e.getMessage());
        return new BizException(ErrorCode.INTERNAL_ERROR, serviceLabel + "不可用，请稍后重试");
    }

    @FunctionalInterface
    private interface RemoteCall<T> {
        T execute();
    }
}

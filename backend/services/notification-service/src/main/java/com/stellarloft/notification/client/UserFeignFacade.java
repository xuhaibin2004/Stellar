package com.stellarloft.notification.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.remote.RemoteErrors;
import com.stellarloft.identity.api.UserBrief;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Map;

/**
 * {@link UserFacade} 的 Feign 实现（notification 侧）。
 *
 * <p>通知列表里作者摘要缺失只是少个昵称，所以 {@code findBriefs} fail-open；
 * 但创建内容前的封禁/禁言校验必须 fail-closed。
 */
public class UserFeignFacade implements UserFacade {

    private static final Logger log = LoggerFactory.getLogger(UserFeignFacade.class);

    private final UserFeignApi api;
    private final ObjectMapper objectMapper;

    public UserFeignFacade(UserFeignApi api, ObjectMapper objectMapper) {
        this.api = api;
        this.objectMapper = objectMapper;
    }

    @Override
    public Map<Long, UserBrief> findBriefs(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        try {
            Map<Long, UserBrief> briefs = unwrap(api.findBriefs(ids));
            return briefs == null ? Map.of() : briefs;
        } catch (RuntimeException e) {
            log.warn("身份服务调用降级: op=findBriefs, err={}", e.toString());
            return Map.of();
        }
    }

    @Override
    public Map<Long, UserBrief> requireBriefs(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, UserBrief> briefs = unwrap(call(() -> api.findBriefs(ids)));
        if (briefs == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务返回空用户摘要");
        }
        return briefs;
    }

    @Override
    public UserBrief requireActiveUser(Long userId) {
        return unwrap(call(() -> api.requireActiveUser(userId)));
    }

    @Override
    public void assertCanCreateContent(Long userId) {
        unwrap(call(() -> api.assertCanCreateContent(userId)));
    }

    private <T> ApiResponse<T> call(RemoteCall<ApiResponse<T>> call) {
        try {
            return call.execute();
        } catch (FeignException e) {
            throw translate(e);
        }
    }

    private <T> T unwrap(ApiResponse<T> response) {
        if (response == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务返回空响应");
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
        log.warn("身份服务不可用: err={}", e.getMessage());
        return new BizException(ErrorCode.INTERNAL_ERROR, "身份服务不可用，请稍后重试");
    }

    @FunctionalInterface
    private interface RemoteCall<T> {
        T execute();
    }
}

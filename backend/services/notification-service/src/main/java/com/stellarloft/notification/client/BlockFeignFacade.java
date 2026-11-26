package com.stellarloft.notification.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.remote.RemoteErrors;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.identity.api.BlockPair;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * {@link BlockFacade} 的 Feign 实现（notification 侧）。
 *
 * <p>拉黑校验属于私信安全守卫：采用 fail-closed 策略，防止身份服务故障期间绕过屏蔽骚扰用户；
 * 游客（任一端为 null）直接短路返回 false，与 {@code BlockServiceImpl} 语义一致。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BlockFeignFacade implements BlockFacade {

    private final BlockFeignApi blockFeignApi;
    private final ObjectMapper objectMapper;

    @Override
    public boolean isBlocked(Long blockerId, Long blockedId) {
        if (blockerId == null || blockedId == null) {
            return false;
        }
        ApiResponse<Boolean> response;
        try {
            response = blockFeignApi.isBlocked(blockerId, blockedId);
        } catch (FeignException e) {
            if (e.status() > 0) {
                throw RemoteErrors.toBizException(e.status(), e.contentUTF8(), objectMapper);
            }
            log.warn("身份服务拉黑检查不可用: blockerId={}, blockedId={}, err={}",
                    blockerId, blockedId, e.getMessage());
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务不可用，请稍后重试");
        }
        if (response == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务返回空响应");
        }
        if (response.code() != ErrorCode.SUCCESS.getCode()) {
            throw new BizException(ErrorCode.of(response.code()), response.message());
        }
        return Boolean.TRUE.equals(response.data());
    }

    @Override
    public Set<BlockPair> findBlockedPairs(Collection<BlockPair> pairs) {
        if (pairs == null || pairs.isEmpty()) {
            return Set.of();
        }
        Set<BlockPair> validPairs = new LinkedHashSet<>();
        for (BlockPair pair : pairs) {
            if (pair != null && pair.blockerId() != null && pair.blockedId() != null) {
                validPairs.add(pair);
            }
        }
        if (validPairs.isEmpty()) {
            return Set.of();
        }
        ApiResponse<Set<BlockPair>> response;
        try {
            response = blockFeignApi.findBlockedPairs(validPairs);
        } catch (FeignException e) {
            if (e.status() > 0) {
                throw RemoteErrors.toBizException(e.status(), e.contentUTF8(), objectMapper);
            }
            log.warn("身份服务批量拉黑检查不可用: count={}, err={}", validPairs.size(), e.getMessage());
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务不可用，请稍后重试");
        }
        if (response == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务返回空响应");
        }
        if (response.code() != ErrorCode.SUCCESS.getCode()) {
            throw new BizException(ErrorCode.of(response.code()), response.message());
        }
        if (response.data() == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "身份服务返回空拉黑结果");
        }
        return response.data();
    }
}

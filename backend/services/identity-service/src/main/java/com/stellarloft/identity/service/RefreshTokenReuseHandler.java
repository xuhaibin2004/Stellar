package com.stellarloft.identity.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * refresh token 重放处置。
 *
 * <p>使用 {@code REQUIRES_NEW}：调用方（refresh）会抛 401 回滚自己的事务，
 * 但重放意味着令牌可能已泄漏，会话家族的全量吊销与审计必须独立提交。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenReuseHandler {

    private final UserTokenService userTokenService;
    private final LoginAuditRecorder loginAuditRecorder;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onReuse(Long userId, String clientIp, String userAgent) {
        try {
            userTokenService.revokeAllByUserId(userId);
        } catch (RuntimeException e) {
            // 吊销失败仍拒绝本次 refresh；下一轮重试会再次触发
            log.error("refresh token 重放后的全量吊销失败: userId={}", userId, e);
        }
        loginAuditRecorder.record(userId, null, LoginAuditRecorder.FAILED,
                "REFRESH_TOKEN_REUSE", clientIp, userAgent);
        log.warn("检测到 refresh token 重放，已吊销该用户全部会话: userId={}", userId);
    }
}

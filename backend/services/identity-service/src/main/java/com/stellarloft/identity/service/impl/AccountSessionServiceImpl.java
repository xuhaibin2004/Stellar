package com.stellarloft.identity.service.impl;

import com.stellarloft.identity.vo.AccountSessionItem;
import com.stellarloft.identity.vo.AccountSessionListResponse;
import com.stellarloft.identity.vo.RevokeAllSessionsResponse;
import com.stellarloft.identity.vo.SessionRevokeResponse;
import com.stellarloft.identity.service.AccountSessionService;
import com.stellarloft.identity.converter.UserTokenConverter;
import com.stellarloft.identity.domain.service.DeviceLabels;
import com.stellarloft.identity.domain.service.IpMask;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.entity.UserToken;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.revocation.TokenRevocationStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;

/**
 * 登录设备管理实现。日志只记 userId / sessionId / current / count，
 * 不打印 IP、UA、token、X-Device-Id。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountSessionServiceImpl implements AccountSessionService {

    private static final int MAX_SESSIONS = 50;

    private final UserTokenService userTokenService;
    private final TokenRevocationStore revocationStore;
    private final JwtProperties jwtProperties;

    @Override
    public AccountSessionListResponse list(Long userId, String currentDeviceId) {
        List<UserToken> rows = userTokenService.listActiveByUserId(userId, MAX_SESSIONS);
        List<AccountSessionItem> items = rows.stream()
                .map(row -> UserTokenConverter.toSession(
                        row,
                        DeviceLabels.of(row.getUserAgent()),
                        IpMask.mask(row.getIp()),
                        currentDeviceId != null && currentDeviceId.equals(row.getDeviceId())))
                .toList();
        return new AccountSessionListResponse(items, items.size());
    }

    @Override
    public SessionRevokeResponse revoke(Long userId, Long sessionId, String currentDeviceId) {
        UserToken row = userTokenService.findActiveByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "登录设备不存在或已下线"));
        boolean current = currentDeviceId != null && currentDeviceId.equals(row.getDeviceId());
        if (!userTokenService.markRevoked(row.getId(), UserTokenService.REASON_SESSION_REVOKED)) {
            throw new BizException(ErrorCode.NOT_FOUND, "登录设备不存在或已下线");
        }
        revokeAccessTokens(row.getSessionId());
        log.info("登录设备已下线: userId={}, sessionId={}, current={}", userId, sessionId, current);
        return new SessionRevokeResponse(true, current);
    }

    @Override
    public RevokeAllSessionsResponse revokeOthers(Long userId, String currentDeviceId) {
        UserTokenService.RevokeOthersResult result = userTokenService.revokeOthers(userId, currentDeviceId);
        result.sessionIds().forEach(this::revokeAccessTokens);
        log.info("其他登录设备已下线: userId={}, count={}", userId, result.count());
        return new RevokeAllSessionsResponse(result.count());
    }

    /** 同步作废该会话家族已签发的 access token；Redis 不可用时 store 按未吊销处理 */
    private void revokeAccessTokens(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return;
        }
        revocationStore.revokeSession(sessionId,
                Duration.ofMinutes(jwtProperties.getAccessTokenExpireMinutes()));
    }
}

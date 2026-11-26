package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.stellarloft.identity.event.UserSessionsRevokedEvent;
import com.stellarloft.identity.entity.UserToken;
import com.stellarloft.identity.map.UserTokenMapper;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.security.revocation.TokenRevocationStore;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 用户刷新令牌持久层实现。
 *
 * <p>{@link #revokeAllByUserId(Long)} 是「全量吊销」的唯一收口：除把 refresh token 标为已吊销外，
 * 还会写入用户级 min_iat，使已经签发出去的 access token 也立即失效
 * （改密 / 重置密码 / 管理员强制下线 / 账号注销都走这里）。
 */
@Service
@RequiredArgsConstructor
public class UserTokenServiceImpl implements UserTokenService {

    private final UserTokenMapper userTokenMapper;
    private final TokenRevocationStore revocationStore;
    private final JwtProperties jwtProperties;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public void save(UserToken token) {
        userTokenMapper.insert(token);
    }

    @Override
    public Optional<UserToken> findValidByHash(String tokenHash) {
        UserToken token = userTokenMapper.selectOne(new LambdaQueryWrapper<UserToken>()
                .eq(UserToken::getTokenHash, tokenHash)
                .isNull(UserToken::getRevokedAt));
        if (token == null || token.getExpiresAt().isBefore(LocalDateTime.now())) {
            return Optional.empty();
        }
        return Optional.of(token);
    }

    @Override
    public Optional<UserToken> findByHash(String tokenHash) {
        return Optional.ofNullable(userTokenMapper.selectOne(new LambdaQueryWrapper<UserToken>()
                .eq(UserToken::getTokenHash, tokenHash)));
    }

    @Override
    public boolean markRevoked(Long id) {
        return markRevoked(id, null);
    }

    @Override
    public boolean markRevoked(Long id, String reason) {
        // 条件更新保证并发安全：两个请求同时轮换同一令牌时，只有一个能成功
        return userTokenMapper.update(null, new LambdaUpdateWrapper<UserToken>()
                .eq(UserToken::getId, id)
                .isNull(UserToken::getRevokedAt)
                .set(UserToken::getRevokedAt, LocalDateTime.now())
                .set(UserToken::getRevokedReason, reason)
                .set(UserToken::getLastUsedAt, LocalDateTime.now())) > 0;
    }

    @Override
    public int revokeAllByUserId(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        int revoked = userTokenMapper.update(null, new LambdaUpdateWrapper<UserToken>()
                .eq(UserToken::getUserId, userId)
                .isNull(UserToken::getRevokedAt)
                .set(UserToken::getRevokedAt, now)
                .set(UserToken::getRevokedReason, REASON_ALL)
                .set(UserToken::getLastUsedAt, now));
        // access token 也要立刻失效：min_iat 覆盖一个完整的 access token 生命周期
        revocationStore.revokeAll(userId,
                Duration.ofMinutes(jwtProperties.getAccessTokenExpireMinutes()));
        // 全量吊销后关闭该用户已建立的 SSE 连接（AFTER_COMMIT 异步执行，失败不影响本事务）
        eventPublisher.publishEvent(new UserSessionsRevokedEvent(userId, REASON_ALL));
        return revoked;
    }

    // ===== 登录设备管理轮次新增 =====

    @Override
    public List<UserToken> listActiveByUserId(Long userId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        return userTokenMapper.selectList(new LambdaQueryWrapper<UserToken>()
                .eq(UserToken::getUserId, userId)
                .isNull(UserToken::getRevokedAt)
                .gt(UserToken::getExpiresAt, LocalDateTime.now())
                .orderByDesc(UserToken::getLastUsedAt)
                .orderByDesc(UserToken::getCreatedAt)
                .last("LIMIT " + safeLimit));
    }

    @Override
    public Optional<UserToken> findActiveByIdAndUserId(Long id, Long userId) {
        return Optional.ofNullable(userTokenMapper.selectOne(new LambdaQueryWrapper<UserToken>()
                .eq(UserToken::getId, id)
                .eq(UserToken::getUserId, userId)
                .isNull(UserToken::getRevokedAt)
                .gt(UserToken::getExpiresAt, LocalDateTime.now())));
    }

    @Override
    public RevokeOthersResult revokeOthers(Long userId, String currentDeviceId) {
        LocalDateTime now = LocalDateTime.now();
        LambdaQueryWrapper<UserToken> query = new LambdaQueryWrapper<UserToken>()
                .eq(UserToken::getUserId, userId)
                .isNull(UserToken::getRevokedAt)
                .gt(UserToken::getExpiresAt, now);
        if (StringUtils.hasText(currentDeviceId)) {
            query.and(w -> w.ne(UserToken::getDeviceId, currentDeviceId)
                    .or().isNull(UserToken::getDeviceId));
        }
        List<UserToken> rows = userTokenMapper.selectList(query);
        int count = 0;
        List<String> sessionIds = new ArrayList<>();
        for (UserToken row : rows) {
            if (!markRevoked(row.getId(), REASON_SESSION_REVOKED)) {
                continue;
            }
            count++;
            if (StringUtils.hasText(row.getSessionId())) {
                sessionIds.add(row.getSessionId());
            }
        }
        return new RevokeOthersResult(count, sessionIds);
    }

    // ===== 管理员账号安全轮次新增 =====

    @Override
    public int countActiveByUserId(Long userId) {
        Long count = userTokenMapper.selectCount(new LambdaQueryWrapper<UserToken>()
                .eq(UserToken::getUserId, userId)
                .isNull(UserToken::getRevokedAt)
                .gt(UserToken::getExpiresAt, LocalDateTime.now()));
        return count == null ? 0 : Math.toIntExact(count);
    }
}

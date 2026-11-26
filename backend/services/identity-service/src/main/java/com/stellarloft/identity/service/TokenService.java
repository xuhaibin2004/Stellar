package com.stellarloft.identity.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.security.JwtProperties;
import com.stellarloft.identity.entity.UserToken;
import com.stellarloft.identity.service.UserTokenService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * 刷新令牌（refresh token）服务。
 *
 * <p>形态：opaque 随机串（32 字节 → Base64URL），而非 JWT —— 吊销/轮换语义最直接。
 * 落库只存 SHA-256 哈希，不存明文；轮换时旧令牌立即失效。
 */
@Service
@RequiredArgsConstructor
public class TokenService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserTokenService userTokenService;
    private final JwtProperties jwtProperties;
    private final RefreshTokenReuseHandler reuseHandler;

    /** 新签发的 refresh token；sessionId 同时用于 access token 的 sid claim */
    public record IssuedRefreshToken(Long userId, String sessionId, String rawToken) {
    }

    /** 轮换出的新令牌；sessionId 与旧行一致，保证同一设备的会话家族不变 */
    public record RotatedRefreshToken(Long userId, String sessionId, String rawToken) {
    }

    /** 已通过状态校验的 refresh 行；rotate 只接受该结果，避免绕过用户状态检查 */
    public record RefreshTokenValidation(Long id, Long userId, String sessionId, String deviceId) {
    }

    /** 签发一个新刷新令牌并落库（哈希），返回明文（仅此一次可读） */
    public IssuedRefreshToken issue(Long userId, String userAgent, String ip) {
        return issue(userId, userAgent, ip, null);
    }

    /** 带 X-Device-Id 的签发重载：设备标识落到 t_user_token.device_id（登录设备管理轮次新增） */
    public IssuedRefreshToken issue(Long userId, String userAgent, String ip, String deviceId) {
        return issue(userId, userAgent, ip, deviceId, UUID.randomUUID().toString());
    }

    /** 指定会话家族 ID 的签发重载：登录时先生成 sid，再同时用于 access/refresh token */
    public IssuedRefreshToken issue(Long userId, String userAgent, String ip,
                                    String deviceId, String sessionId) {
        String rawToken = generateOpaqueToken();
        LocalDateTime now = LocalDateTime.now();
        String effectiveSessionId = sessionId == null ? UUID.randomUUID().toString() : sessionId;
        UserToken row = new UserToken();
        row.setUserId(userId);
        row.setTokenHash(sha256Hex(rawToken));
        row.setUserAgent(truncate(userAgent, 255));
        row.setIp(truncate(ip, 45));
        row.setDeviceId(truncate(deviceId, 64));
        row.setSessionId(effectiveSessionId);
        row.setLastUsedAt(now);
        row.setExpiresAt(now.plusDays(jwtProperties.getRefreshTokenExpireDays()));
        row.setCreatedAt(now);
        userTokenService.save(row);
        return new IssuedRefreshToken(userId, effectiveSessionId, rawToken);
    }

    /**
     * 校验 refresh token 并返回所属会话，不产生任何写入。
     *
     * <p>已轮换令牌被再次提交视为重放：独立事务全量吊销并写审计，然后抛 10003。
     * 登出/管理员吊销的行只返回 10003，不重复触发家族吊销。
     */
    public RefreshTokenValidation validate(String rawToken, String clientIp, String userAgent) {
        UserToken row = userTokenService.findByHash(sha256Hex(rawToken))
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED));
        if (row.getRevokedAt() != null) {
            if (UserTokenService.REASON_ROTATED.equals(row.getRevokedReason())) {
                reuseHandler.onReuse(row.getUserId(), clientIp, userAgent);
            }
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (row.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return new RefreshTokenValidation(row.getId(), row.getUserId(), row.getSessionId(), row.getDeviceId());
    }

    /**
     * 校验并轮换：旧 refreshToken 立即失效，返回新令牌与所属用户。
     * 并发轮换被抢先同样按重放处理，抛 10003。
     */
    public RotatedRefreshToken rotate(RefreshTokenValidation session, String userAgent, String ip, String deviceId) {
        // 条件吊销保证并发安全：两个请求同时轮换同一令牌时，只有一个能成功
        if (!userTokenService.markRevoked(session.id(), UserTokenService.REASON_ROTATED)) {
            reuseHandler.onReuse(session.userId(), ip, userAgent);
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        IssuedRefreshToken issued = issue(session.userId(), userAgent, ip, deviceId, session.sessionId());
        return new RotatedRefreshToken(issued.userId(), issued.sessionId(), issued.rawToken());
    }

    /**
     * 登出：校验令牌属于当前用户且有效后吊销。
     * 不存在 / 不属于当前用户 / 已吊销 / 已过期统一抛 10003（即重复登出返回 401）。
     */
    public String revoke(String rawToken, Long userId) {
        UserToken row = userTokenService.findByHash(sha256Hex(rawToken))
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED));
        if (!row.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (row.getRevokedAt() != null || row.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (!userTokenService.markRevoked(row.getId(), UserTokenService.REASON_LOGOUT)) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return row.getSessionId();
    }

    /** 生成 opaque 刷新令牌：32 字节 CSPRNG → Base64URL（43 字符） */
    private static String generateOpaqueToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256Hex(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // JVM 必带 SHA-256，理论不可达
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }
}

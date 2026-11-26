package com.stellarloft.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.UUID;

/**
 * JWT 访问令牌（access token）的签发与解析。
 * claims：sub=用户 ID、role=角色、iat=签发时间、exp=过期时间、jti=令牌唯一 ID、
 * sid=会话家族 ID（可选，用于单设备下线）；签名算法 HS256。
 * 两步验证轮次：access 带 scope=access；5 分钟挑战令牌 scope=2fa，不能当 access 用。
 *
 * <p>jti 是「单令牌吊销（登出）」与「挑战令牌单次消费」的抓手：没有它只能按用户整体踢下线。
 *
 * <p>刷新令牌（refresh token）不使用 JWT，见 auth 模块的 TokenService。
 */
@RequiredArgsConstructor
public class JwtTokenProvider {

    private final JwtProperties properties;

    private SecretKey secretKey;
    private long accessTokenTtlMillis;
    private long challengeTtlMillis;

    @PostConstruct
    void init() {
        String secret = properties.getSecret();
        byte[] secretBytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            // 启动即失败：防止弱 secret 上生产
            throw new IllegalStateException("JWT secret 未配置或长度不足 32 字节，请通过环境变量 STELLAR_JWT_SECRET 提供");
        }
        this.secretKey = Keys.hmacShaKeyFor(secretBytes);
        this.accessTokenTtlMillis = properties.getAccessTokenExpireMinutes() * 60_000L;
        this.challengeTtlMillis = properties.getTwoFactorChallengeMinutes() * 60_000L;
    }

    /** 签发 access token：scope=access（旧 token 没有 scope 也继续接受） */
    public String createAccessToken(Long userId, String role) {
        return createAccessToken(userId, role, null);
    }

    /**
     * 签发带会话家族 ID 的 access token。
     *
     * @param sessionId 登录设备的会话家族 ID；为 null 时不写 sid（兼容旧调用）
     */
    public String createAccessToken(Long userId, String role, String sessionId) {
        Date now = new Date();
        JwtBuilder builder = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(String.valueOf(userId))
                .claim("role", role)
                .claim("scope", "access")
                .issuedAt(now)
                .expiration(new Date(now.getTime() + accessTokenTtlMillis))
                .signWith(secretKey, Jwts.SIG.HS256);
        if (sessionId != null) {
            builder.claim("sid", sessionId);
        }
        return builder.compact();
    }

    /** 挑战令牌主体：密码已通过、等待第二步；jti 用于保证该挑战只能被消费一次 */
    public record TwoFactorChallenge(Long userId, String role, String jti) {
    }

    /** 签发 2FA 挑战令牌：scope=2fa，5 分钟，不能当 access token 用 */
    public String createTwoFactorChallenge(Long userId, String role) {
        Date now = new Date();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(String.valueOf(userId))
                .claim("role", role)
                .claim("scope", "2fa")
                .issuedAt(now)
                .expiration(new Date(now.getTime() + challengeTtlMillis))
                .signWith(secretKey, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 解析并校验 access token。
     *
     * @throws io.jsonwebtoken.JwtException token 伪造、格式错误、已过期或为 2FA 挑战令牌
     */
    public Claims parseAccessToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        if ("2fa".equals(claims.get("scope", String.class))) {
            throw new JwtException("2FA challenge token cannot be used as access token");
        }
        return claims;
    }

    /** 解析 2FA 挑战令牌；scope 不是 2fa（含普通 access token）一律拒绝 */
    public TwoFactorChallenge parseTwoFactorChallenge(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        if (!"2fa".equals(claims.get("scope", String.class))) {
            throw new JwtException("not a 2FA challenge token");
        }
        return new TwoFactorChallenge(Long.valueOf(claims.getSubject()),
                claims.get("role", String.class), claims.getId());
    }
}

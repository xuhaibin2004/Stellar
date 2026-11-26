package com.stellarloft.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenProviderTwoFactorTest {

    private JwtTokenProvider provider;

    private static final String SECRET = "unit-test-secret-0123456789-abc-def-32";

    private Claims claimsOf(String token) {
        return Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(SECRET.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        provider = new JwtTokenProvider(properties);
        provider.init();
    }

    @Test
    @DisplayName("access token：scope=access，可正常解析")
    void accessTokenHasScope() {
        String token = provider.createAccessToken(7L, "USER");

        Claims claims = provider.parseAccessToken(token);
        assertThat(claims.getSubject()).isEqualTo("7");
        assertThat(claims.get("scope", String.class)).isEqualTo("access");
        assertThat(claims.get("role", String.class)).isEqualTo("USER");
    }

    @Test
    @DisplayName("挑战令牌：scope=2fa，可被 parseTwoFactorChallenge 解析")
    void challengeRoundTrip() {
        String token = provider.createTwoFactorChallenge(7L, "USER");

        JwtTokenProvider.TwoFactorChallenge challenge = provider.parseTwoFactorChallenge(token);
        assertThat(challenge.userId()).isEqualTo(7L);
        assertThat(challenge.role()).isEqualTo("USER");
    }

    @Test
    @DisplayName("挑战令牌不能当 access token 用：parseAccessToken 拒绝")
    void challengeRejectedAsAccess() {
        String token = provider.createTwoFactorChallenge(7L, "USER");

        assertThatThrownBy(() -> provider.parseAccessToken(token))
                .isInstanceOf(JwtException.class);
    }

    @Test
    @DisplayName("access token 不能当挑战令牌用")
    void accessRejectedAsChallenge() {
        String token = provider.createAccessToken(7L, "USER");

        assertThatThrownBy(() -> provider.parseTwoFactorChallenge(token))
                .isInstanceOf(JwtException.class);
    }

    @Test
    @DisplayName("挑战令牌 TTL 默认 5 分钟")
    void challengeTtlFiveMinutes() {
        String token = provider.createTwoFactorChallenge(7L, "USER");

        Claims claims = claimsOf(token);
        long ttlSeconds = (claims.getExpiration().getTime() - claims.getIssuedAt().getTime()) / 1000;
        assertThat(ttlSeconds).isEqualTo(300);
    }

    @Test
    @DisplayName("挑战令牌 TTL 可配置（1 分钟 → 60 秒）")
    void challengeTtlConfigurable() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(SECRET);
        properties.setTwoFactorChallengeMinutes(1);
        JwtTokenProvider custom = new JwtTokenProvider(properties);
        custom.init();

        Claims claims = claimsOf(custom.createTwoFactorChallenge(7L, "USER"));

        assertThat((claims.getExpiration().getTime() - claims.getIssuedAt().getTime()) / 1000).isEqualTo(60);
    }

    @Test
    @DisplayName("access token TTL 仍是 30 分钟（scope 追加不影响既有口径）")
    void accessTtlUnchanged() {
        Claims claims = provider.parseAccessToken(provider.createAccessToken(7L, "USER"));

        assertThat((claims.getExpiration().getTime() - claims.getIssuedAt().getTime()) / 1000).isEqualTo(1800);
    }

    @Test
    @DisplayName("伪造 / 垃圾令牌：两个 parse 都拒绝")
    void garbageTokens() {
        assertThatThrownBy(() -> provider.parseTwoFactorChallenge("garbage"))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> provider.parseAccessToken("garbage"))
                .isInstanceOf(JwtException.class);
    }
}

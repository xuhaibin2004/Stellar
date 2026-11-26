package com.stellarloft.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenProviderTest {

    private static final String OK_SECRET = "unit-test-secret-key-0123456789abcdef0123456789abcdef";

    private JwtTokenProvider newProvider(String secret, int accessMinutes) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        properties.setAccessTokenExpireMinutes(accessMinutes);
        JwtTokenProvider provider = new JwtTokenProvider(properties);
        provider.init();
        return provider;
    }

    @Test
    @DisplayName("签发与解析往返：sub=userId、role 正确")
    void createAndParse() {
        JwtTokenProvider provider = newProvider(OK_SECRET, 30);
        String token = provider.createAccessToken(42L, "USER");
        Claims claims = provider.parseAccessToken(token);
        assertThat(claims.getSubject()).isEqualTo("42");
        assertThat(claims.get("role", String.class)).isEqualTo("USER");
        assertThat(claims.getExpiration()).isAfter(claims.getIssuedAt());
    }

    @Test
    @DisplayName("带会话家族 ID 的 access token 携带 sid；旧两参调用不写 sid")
    void accessTokenCarriesOptionalSessionId() {
        JwtTokenProvider provider = newProvider(OK_SECRET, 30);

        Claims withSid = provider.parseAccessToken(provider.createAccessToken(42L, "USER", "session-1"));
        Claims withoutSid = provider.parseAccessToken(provider.createAccessToken(42L, "USER"));

        assertThat(withSid.get("sid", String.class)).isEqualTo("session-1");
        assertThat(withoutSid.get("sid", String.class)).isNull();
    }

    @Test
    @DisplayName("过期 token 解析抛 ExpiredJwtException")
    void expiredTokenRejected() {
        JwtTokenProvider provider = newProvider(OK_SECRET, -1);
        String token = provider.createAccessToken(42L, "USER");
        assertThatThrownBy(() -> provider.parseAccessToken(token)).isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    @DisplayName("被篡改的 token 解析抛 JwtException")
    void tamperedTokenRejected() {
        JwtTokenProvider provider = newProvider(OK_SECRET, 30);
        String token = provider.createAccessToken(42L, "USER");
        String tampered = token.substring(0, token.length() - 3) + "abc";
        assertThatThrownBy(() -> provider.parseAccessToken(tampered)).isInstanceOf(JwtException.class);
    }

    @Test
    @DisplayName("secret 少于 32 字节时启动失败")
    void shortSecretRejected() {
        assertThatThrownBy(() -> newProvider("short-secret", 30))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32");
    }
}

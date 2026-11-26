package com.stellarloft.identity.domain.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * OAuth 2.0 CSRF state 与 PKCE（RFC 7636 S256）工具类。
 */
public final class PkceUtils {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    /** 32 字节（256 bit）随机熵，Base64URL 编码后为 43 字符，满足 RFC 7636 43–128 字符要求 */
    private static final int ENTROPY_BYTES = 32;

    private PkceUtils() {
    }

    /** 生成高熵一次性 CSRF state */
    public static String generateState() {
        return randomUrlSafeToken();
    }

    /** 生成高熵 PKCE code_verifier（43 字符 URL-Safe Base64） */
    public static String generateCodeVerifier() {
        return randomUrlSafeToken();
    }

    /** 计算 RFC 7636 S256 code_challenge = BASE64URL(SHA256(ASCII(code_verifier))) */
    public static String s256Challenge(String codeVerifier) {
        if (codeVerifier == null || codeVerifier.isBlank()) {
            throw new IllegalArgumentException("codeVerifier must not be blank");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return URL_ENCODER.encodeToString(hashed);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String randomUrlSafeToken() {
        byte[] bytes = new byte[ENTROPY_BYTES];
        RANDOM.nextBytes(bytes);
        return URL_ENCODER.encodeToString(bytes);
    }
}

package com.stellarloft.identity.domain.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import com.stellarloft.identity.service.TokenService;

/**
 * 账号令牌工具：32 字节 CSPRNG → Base64URL（43 字符）；库里只存 SHA-256 十六进制。
 *
 * <p>与 auth 模块的 TokenService 同口径，但刻意不复用它的 private 方法：
 * auth 的令牌是 refresh token，账号令牌的 TTL / 用途 / 表都不同，混用会让两套生命周期耦合。
 */
public final class AccountTokens {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private AccountTokens() {
    }

    /** 生成明文令牌：43 字符、URL 安全、无填充；只返回给调用方一次，不落库 */
    public static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** SHA-256 十六进制（64 字符小写）；null 返回 null，由调用方决定是否报错 */
    public static String sha256Hex(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            char[] out = new char[hash.length * 2];
            for (int i = 0; i < hash.length; i++) {
                int value = hash[i] & 0xFF;
                out[i * 2] = HEX[value >>> 4];
                out[i * 2 + 1] = HEX[value & 0x0F];
            }
            return new String(out);
        } catch (NoSuchAlgorithmException e) {
            // JDK 必须提供 SHA-256；走到这里说明运行环境坏了
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}

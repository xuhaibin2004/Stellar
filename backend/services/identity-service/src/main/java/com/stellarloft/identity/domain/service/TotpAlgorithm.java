package com.stellarloft.identity.domain.service;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import com.stellarloft.identity.service.UserService;

/**
 * RFC 6238 TOTP（SHA1 / 6 位 / 30 秒 / ±1 个时间步）。
 * verify 只做快速过滤；真正的防重放由 UserService.advanceTotpStep 的条件 UPDATE 保证。
 */
public final class TotpAlgorithm {

    public static final int DIGITS = 6;
    public static final int PERIOD_SECONDS = 30;
    public static final int WINDOW_STEPS = 1;
    public static final int SECRET_BYTES = 20;
    private static final int[] POWERS = {1, 10, 100, 1_000, 10_000, 100_000, 1_000_000};
    private static final SecureRandom RANDOM = new SecureRandom();

    private TotpAlgorithm() {
    }

    /** 20 字节 CSPRNG 种子 */
    public static byte[] randomSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    /** Unix 时间步：epochSecond / 30 */
    public static long stepAt(Instant instant) {
        return instant.getEpochSecond() / PERIOD_SECONDS;
    }

    /** RFC 6238：HMAC-SHA1 + 动态截断，输出 6 位十进制（左补 0） */
    public static String code(byte[] secret, long step) {
        byte[] counter = ByteBuffer.allocate(8).putLong(step).array();
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(counter);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            return String.format(Locale.ROOT, "%06d", binary % POWERS[DIGITS]);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA1 不可用", e);
        }
    }

    /**
     * 校验 ±1 个时间步；lastUsedStep 不为 null 时只接受更大的 step（防重放）。
     * 返回命中的 step；不匹配返回 null。
     */
    public static Long verify(byte[] secret, String code, Instant now, Long lastUsedStep) {
        if (code == null || !code.matches("\\d{6}")) {
            return null;
        }
        long current = stepAt(now);
        for (long step = current - WINDOW_STEPS; step <= current + WINDOW_STEPS; step++) {
            if (step < 0) {
                continue;
            }
            if (lastUsedStep != null && step <= lastUsedStep) {
                continue;
            }
            if (MessageDigest.isEqual(code(secret, step).getBytes(StandardCharsets.US_ASCII),
                    code.getBytes(StandardCharsets.US_ASCII))) {
                return step;
            }
        }
        return null;
    }

    /** otpauth://totp/StellarLoft:username?secret=<base32> */
    public static String otpauthUri(String issuer, String account, String base32Secret) {
        return "otpauth://totp/" + urlEncode(issuer) + ":" + urlEncode(account)
                + "?secret=" + base32Secret
                + "&issuer=" + urlEncode(issuer)
                + "&algorithm=SHA1&digits=6&period=30";
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}

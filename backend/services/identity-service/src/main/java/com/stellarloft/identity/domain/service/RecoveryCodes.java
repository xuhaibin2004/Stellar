package com.stellarloft.identity.domain.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * 恢复码纯函数：10 个 × 80 bit，格式 XXXX-XXXX-XXXX-XXXX；库里只存 SHA-256。
 * 明文只经 Service 局部变量与响应 DTO 出现一次，不写日志、不落库。
 */
public final class RecoveryCodes {

    public static final int COUNT = 10;
    public static final int BYTES = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    private RecoveryCodes() {
    }

    /** 生成 10 个 XXXX-XXXX-XXXX-XXXX 形式的明文恢复码（仅此一次返回给前端） */
    public static List<String> generate() {
        List<String> codes = new ArrayList<>(COUNT);
        for (int i = 0; i < COUNT; i++) {
            byte[] bytes = new byte[BYTES];
            RANDOM.nextBytes(bytes);
            String raw = Base32.encode(bytes);
            codes.add(raw.substring(0, 4) + "-" + raw.substring(4, 8) + "-"
                    + raw.substring(8, 12) + "-" + raw.substring(12, 16));
        }
        return codes;
    }

    /** 去连字符 / 空格并转大写；长度必须为 16 且只含 A-Z2-7，否则 null */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z2-7]", "");
        return normalized.length() == 16 ? normalized : null;
    }

    /** SHA-256(规范化恢复码) 小写十六进制 */
    public static String hash(String normalized) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
package com.stellarloft.identity.domain.service;

import java.net.URI;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * 第三方 OAuth 首次自动建号时的资料规整与唯一用户名生成工具。
 *
 * <p>本系统用户名约束：{@code ^[a-z0-9_]{3,20}$}（全小写存储）；昵称 ≤ 32 字符；简介 ≤ 255 字符；
 * 头像仅放行 {@code https://} 地址（≤ 255 字符），防止将非安全协议 URL 写入用户资料。
 */
public final class OAuthUsernameGenerator {

    public static final int MIN_USERNAME_LEN = 3;
    public static final int MAX_USERNAME_LEN = 20;
    public static final int MAX_NICKNAME_LEN = 32;
    public static final int MAX_BIO_LEN = 255;
    public static final int MAX_AVATAR_URL_LEN = 255;

    private static final String SUFFIX_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private OAuthUsernameGenerator() {
    }

    /**
     * 将 GitHub login 规整为合法的基础候选用户名（严格匹配 {@code ^[a-z0-9_]{3,20}$}）。
     */
    public static String normalizeBaseUsername(String githubLogin) {
        String raw = githubLogin == null ? "" : githubLogin.trim().toLowerCase(Locale.ROOT);
        String sanitized = raw.replaceAll("[^a-z0-9_]", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_+|_+$", "");
        if (sanitized.isEmpty()) {
            return "gh_user";
        }
        if (sanitized.length() < MIN_USERNAME_LEN) {
            sanitized = "gh_" + sanitized;
        }
        if (sanitized.length() > MAX_USERNAME_LEN) {
            sanitized = sanitized.substring(0, MAX_USERNAME_LEN).replaceAll("_+$", "");
            if (sanitized.length() < MIN_USERNAME_LEN) {
                sanitized = "gh_" + randomSuffix(6);
            }
        }
        return sanitized;
    }

    /** 为冲突的基础用户名拼接 4 位小写字母/数字随机后缀（总长不超过 20） */
    public static String withRandomSuffix(String baseUsername) {
        String base = normalizeBaseUsername(baseUsername);
        int maxPrefix = MAX_USERNAME_LEN - 5; // 预留 "_" + 4 位后缀
        String prefix = base.length() > maxPrefix ? base.substring(0, maxPrefix) : base;
        prefix = prefix.replaceAll("_+$", "");
        if (prefix.isEmpty()) {
            prefix = "gh";
        }
        return prefix + "_" + randomSuffix(4);
    }

    /** 多次冲突后的兜底随机用户名：{@code gh_<10位随机小写字母数字>}（13 位，恒合法） */
    public static String fallbackUsername() {
        return "gh_" + randomSuffix(10);
    }

    /** 规整昵称：优先 GitHub name，其次 login，再其次生成的 username；截断至 32 字符 */
    public static String normalizeNickname(String name, String login, String fallbackUsername) {
        String candidate = firstNonBlank(name, login, fallbackUsername);
        return truncate(candidate.trim(), MAX_NICKNAME_LEN);
    }

    /** 规整简介：空白返回 null，超长截断至 255 字符 */
    public static String normalizeBio(String bio) {
        if (bio == null || bio.isBlank()) {
            return null;
        }
        return truncate(bio.trim(), MAX_BIO_LEN);
    }

    /** 规整头像 URL：仅接受合法 {@code https://} 且长度 ≤ 255 的 URL，否则返回 null */
    public static String sanitizeAvatarUrl(String avatarUrl) {
        if (avatarUrl == null || avatarUrl.isBlank()) {
            return null;
        }
        String trimmed = avatarUrl.trim();
        if (trimmed.length() > MAX_AVATAR_URL_LEN) {
            return null;
        }
        try {
            URI uri = URI.create(trimmed);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank()) {
                return null;
            }
            return trimmed;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "gh_user";
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen);
    }

    private static String randomSuffix(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(SUFFIX_ALPHABET.charAt(RANDOM.nextInt(SUFFIX_ALPHABET.length())));
        }
        return sb.toString();
    }
}

package com.stellarloft.identity.domain.service;

import java.security.SecureRandom;
import java.util.Locale;

/**
 * 注册邮箱验证码的生成与派生工具。
 *
 * <p>三件事必须成对出现，因此集中在这里，避免调用方各写一遍：
 * <ul>
 *   <li>{@link #newCode()}：6 位数字（含前导 0），{@code SecureRandom} 生成；</li>
 *   <li>{@link #key(String)}：邮箱 → 存储键（SHA-256），<b>邮箱本身不进 Redis key</b>；</li>
 *   <li>{@link #hash(String, String)}：邮箱 + 码 → 存储值里的摘要，库里不存明文码。</li>
 * </ul>
 *
 * <p>邮箱统一按小写参与派生，与注册时的落库口径一致（大小写不同的同一邮箱共享一份验证码）。
 */
public final class RegistrationCodes {

    /** 验证码位数：与前端输入框、邮件模板、{@code RegisterRequest.emailCode} 的校验口径一致 */
    public static final int LENGTH = 6;

    private static final int BOUND = 1_000_000;

    private static final SecureRandom RANDOM = new SecureRandom();

    private RegistrationCodes() {
    }

    /** 生成 6 位数字验证码（前导 0 保留，例如 "000123"） */
    public static String newCode() {
        return String.format(Locale.ROOT, "%0" + LENGTH + "d", RANDOM.nextInt(BOUND));
    }

    /** 邮箱 → 存储键摘要（SHA-256 十六进制，64 字符） */
    public static String key(String email) {
        return AccountTokens.sha256Hex(normalize(email));
    }

    /** 邮箱 + 码 → 摘要；校验时用同样方式重算并比对，明文码不落库 */
    public static String hash(String email, String code) {
        return AccountTokens.sha256Hex(normalize(email) + ":" + code);
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}

package com.stellarloft.mail.domain.service;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * 退订 token：32 字节 SecureRandom → base64url（43 字符）。
 *
 * <p>高熵（256 位）+ URL 安全（无 + / =），可以直接放进邮件里的查询参数；
 * 不存明文以外的任何用户信息，token 本身就是唯一凭证。
 */
public final class MailTokens {

    private static final SecureRandom RANDOM = new SecureRandom();

    public static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private MailTokens() {
    }
}
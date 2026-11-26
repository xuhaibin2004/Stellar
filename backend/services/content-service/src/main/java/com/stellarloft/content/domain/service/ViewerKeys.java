package com.stellarloft.content.domain.service;

import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 浏览去重的「查看者标识」生成工具。
 *
 * <p>登录用户用 {@code u:{userId}}（稳定、可精确去重）；
 * 游客没有 ID，用 {@code g:{sha256(ip) 十六进制小写}} 代替，避免明文 IP 落库。
 * 注意：同一出口 IP（NAT / 公司网关）下的多个游客会互相去重，属已知取舍。
 */
public final class ViewerKeys {

    private ViewerKeys() {
    }

    /**
     * 生成查看者 key。
     *
     * @param viewerId 当前登录用户 ID（游客为 null）
     * @param clientIp 客户端 IP（游客用；已登录时忽略）
     */
    public static String of(Long viewerId, String clientIp) {
        if (viewerId != null) {
            return "u:" + viewerId;
        }
        String ip = StringUtils.hasText(clientIp) ? clientIp.trim() : "unknown";
        return "g:" + sha256Hex(ip);
    }

    /** SHA-256 → 64 位十六进制小写（与 t_user_token.token_hash 的输出风格一致） */
    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            // JVM 规范要求必须支持 SHA-256，走到这里说明运行环境异常
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }
}
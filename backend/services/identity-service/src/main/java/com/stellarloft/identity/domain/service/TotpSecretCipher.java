package com.stellarloft.identity.domain.service;

import com.stellarloft.security.JwtProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * TOTP 种子的 AES-GCM 加解密：12 字节随机 IV + 密文 + 128-bit tag，Base64URL 无填充，前缀 v1:。
 * 默认密钥从 JWT secret 派生；独立配置 STELLAR_TOTP_KEY 后轮换 JWT secret 不影响已启用用户
 * （但轮换 TOTP_KEY 本身会让旧种子不可解密，见取舍 151）。
 */
@Component
public class TotpSecretCipher {

    private static final String PREFIX = "v1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public TotpSecretCipher(@Value("${stellar.security.totp-key:}") String configuredKey,
                            JwtProperties jwtProperties) {
        String material = StringUtils.hasText(configuredKey)
                ? configuredKey
                : jwtProperties.getSecret();
        if (!StringUtils.hasText(material)) {
            throw new IllegalStateException("TOTP 加密密钥未配置：请设置 STELLAR_TOTP_KEY 或 STELLAR_JWT_SECRET");
        }
        byte[] keyBytes = sha256(("stellarloft-totp:" + material).getBytes(StandardCharsets.UTF_8));
        this.key = new SecretKeySpec(keyBytes, "AES");
    }

    /** AES-GCM：12 字节随机 IV + 密文 + 16 字节 tag，Base64URL 无填充，前缀 v1: */
    public String encrypt(String plaintext) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(combined);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("TOTP 种子加密失败", e);
        }
    }

    public String decrypt(String encrypted) {
        if (encrypted == null || !encrypted.startsWith(PREFIX)) {
            throw new IllegalArgumentException("TOTP 密文格式不正确");
        }
        try {
            byte[] combined = Base64.getUrlDecoder().decode(encrypted.substring(PREFIX.length()));
            if (combined.length <= IV_BYTES) {
                throw new IllegalArgumentException("TOTP 密文长度不正确");
            }
            byte[] iv = Arrays.copyOfRange(combined, 0, IV_BYTES);
            byte[] ciphertext = Arrays.copyOfRange(combined, IV_BYTES, combined.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("TOTP 种子解密失败", e);
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
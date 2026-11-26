package com.stellarloft.identity.domain.service;

import java.io.ByteArrayOutputStream;
import java.util.Locale;

/**
 * RFC 4648 标准 Base32（字母表 A-Z2-7），无 '=' 填充。
 * TOTP 种子的编解码专用：decode 大小写不敏感，忽略 '='、空格与连字符。
 */
public final class Base32 {

    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
    private static final String ALPHABET_TEXT = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private Base32() {
    }

    /** 编码为无 '=' 填充的大写 Base32 */
    public static String encode(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }
        StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                out.append(ALPHABET[(buffer >> (bitsLeft - 5)) & 0x1F]);
                bitsLeft -= 5;
            }
        }
        if (bitsLeft > 0) {
            out.append(ALPHABET[(buffer << (5 - bitsLeft)) & 0x1F]);
        }
        return out.toString();
    }

    /** 解码：大小写不敏感，忽略 '='、空格与连字符；非法字符抛 IllegalArgumentException */
    public static byte[] decode(String text) {
        if (text == null) {
            throw new IllegalArgumentException("Base32 输入为空");
        }
        String normalized = text.toUpperCase(Locale.ROOT)
                .replace("=", "")
                .replace(" ", "")
                .replace("-", "");
        if (normalized.isEmpty()) {
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(normalized.length() * 5 / 8);
        int buffer = 0;
        int bitsLeft = 0;
        for (int i = 0; i < normalized.length(); i++) {
            int value = ALPHABET_TEXT.indexOf(normalized.charAt(i));
            if (value < 0) {
                throw new IllegalArgumentException("非法 Base32 字符: " + normalized.charAt(i));
            }
            buffer = (buffer << 5) | value;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out.write((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out.toByteArray();
    }
}
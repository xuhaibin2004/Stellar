package com.stellarloft.identity.domain.service;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 账号令牌用途：三值共表，TTL 不同。
 *
 * <p>parse 对 null / 未知 / 大小写不符一律返回 null，调用方按「无效令牌」处理；
 * 不要用 valueOf（未知值会抛 IllegalArgumentException，变成 500）。
 */
public enum AccountTokenPurpose {

    /** 验证当前邮箱：链接发到当前邮箱，确认后写 email_verified_at */
    VERIFY_EMAIL("验证邮箱", Duration.ofHours(24)),

    /** 换绑 / 绑定邮箱：链接发到新邮箱，确认后改 email 并写 email_verified_at */
    CHANGE_EMAIL("更换邮箱", Duration.ofHours(24)),

    /** 重置密码：链接发到当前邮箱，确认后改 password_hash 并吊销全部 refresh token */
    RESET_PASSWORD("重置密码", Duration.ofMinutes(30)),

    /** 注销账号：链接发到当前邮箱，确认后执行注销（第二十五轮新增） */
    DELETE_ACCOUNT("注销账号", Duration.ofHours(24));

    private final String label;
    private final Duration ttl;

    AccountTokenPurpose(String label, Duration ttl) {
        this.label = label;
        this.ttl = ttl;
    }

    public String label() {
        return label;
    }

    public Duration ttl() {
        return ttl;
    }

    public LocalDateTime expiresAt(LocalDateTime issuedAt) {
        return issuedAt.plus(ttl);
    }

    public boolean isEmailPurpose() {
        return this != RESET_PASSWORD;
    }

    public static AccountTokenPurpose parse(String value) {
        if (value == null) {
            return null;
        }
        for (AccountTokenPurpose purpose : values()) {
            if (purpose.name().equals(value)) {
                return purpose;
            }
        }
        return null;
    }
}
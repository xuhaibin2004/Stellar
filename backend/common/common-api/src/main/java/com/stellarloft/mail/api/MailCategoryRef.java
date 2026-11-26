package com.stellarloft.mail.api;

import java.util.Locale;

/**
 * 邮件类别镜像枚举（与 {@code stellar-mail} 内部契约对齐，core 不直接依赖 {@code com.stellarloft.mail.*}）。
 */
public enum MailCategoryRef {

    COMMENT("评论与回复"),
    MENTION("@提醒"),
    QA("问答"),
    FOLLOW("关注"),
    DIGEST("通知摘要"),
    SECURITY("账号与安全"),
    TEST("测试邮件");

    private final String label;

    MailCategoryRef(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 数据库 / outbox 字符串转枚举；未知值返回 null（供统计与容错使用）。 */
    public static MailCategoryRef parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return MailCategoryRef.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
package com.stellarloft.mail.domain.service;


/**
 * 邮件类别。
 *
 * <p>「站内通知类型 → 邮件类别」的映射刻意不放在这里，而是放在
 * {@code com.stellarloft.notification.infrastructure.persistence.NotificationEmailMapper}（防腐层）：
 * mail 模块不 import notification，反之才允许。这样新增通知类型只改一处。
 */
public enum MailCategory {

    COMMENT("评论与回复"),
    MENTION("@提醒"),
    QA("问答"),
    FOLLOW("关注"),
    DIGEST("通知摘要"),
    SECURITY("账号与安全"),
    TEST("测试邮件");

    private final String label;

    MailCategory(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 可退订类别：SECURITY / TEST 不提供退订链接（安全邮件给设置入口，测试邮件不打扰） */
    public boolean isUnsubscribable() {
        return this != SECURITY && this != TEST;
    }

    /** 数据库 / outbox 里的字符串 → 枚举；未知值返回 null（调度器标 SKIPPED，不重试） */
    public static MailCategory parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

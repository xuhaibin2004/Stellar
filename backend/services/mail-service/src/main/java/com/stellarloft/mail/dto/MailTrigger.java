package com.stellarloft.mail.dto;

import com.stellarloft.mail.domain.service.MailCategory;

/**
 * 通知侧 → 邮件侧的防腐层入参：只带中性字段，不带 NotificationResponse / 通知实体。
 *
 * <p>由 {@code NotificationEventListener} / {@code MentionNotificationListener} 构造：
 * 它们知道「哪种通知该发哪类邮件、跳转到哪个前端路径」，mail 模块不需要知道通知类型。
 *
 * @param recipientId    接收者用户 ID（不是触发者）
 * @param category       邮件类别
 * @param notificationId 来源站内通知 ID，用于 dedupe_key = N:{id}
 * @param content        站内通知的文案快照，直接作为邮件正文
 * @param linkPath       站内相对路径（如 /posts/123#comment-456），由通知监听器拼好
 */
public record MailTrigger(Long recipientId, MailCategory category, Long notificationId,
                          String content, String linkPath) {
}

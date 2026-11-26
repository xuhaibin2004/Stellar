package com.stellarloft.mail.api;

/**
 * 站内通知同步邮件入队防腐层传输对象（core 域 → 邮件客户端门面）。
 */
public record MailTriggerDto(
        Long recipientId,
        MailCategoryRef category,
        Long notificationId,
        String content,
        String linkPath
) {
}
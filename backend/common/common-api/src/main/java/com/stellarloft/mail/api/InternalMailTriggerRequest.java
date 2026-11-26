package com.stellarloft.mail.api;

/**
 * 内部接口 I3：站内通知同步邮件入队请求。
 */
public record InternalMailTriggerRequest(
        Long recipientId,
        String category,
        Long notificationId,
        String content,
        String linkPath
) {
}

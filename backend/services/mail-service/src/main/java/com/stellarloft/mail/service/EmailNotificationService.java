package com.stellarloft.mail.service;

import com.stellarloft.mail.dto.DigestMailTrigger;
import com.stellarloft.mail.dto.MailTrigger;

/**
 * 邮件入队：把站内通知镜像成 t_email_outbox 的一行，不在这里发信。
 *
 * <p>入队只写库：业务事务不被 SMTP 阻塞；真正投递由 {@code EmailDispatcher} 异步完成，
 * 失败可重试、退订可在投递前生效。
 */
public interface EmailNotificationService {

    /** 站内通知 → 邮件 outbox；偏好关闭 / 无邮箱 / 限流 / 重复时静默返回 */
    void enqueue(MailTrigger trigger);

    /** 摘要邮件：偏好关闭 / 无邮箱 / 限流 / 重复时静默返回；不要求 notificationId */
    void enqueueDigest(DigestMailTrigger trigger);

    /** 测试邮件：无邮箱 400/10001；1 封/分钟、每小时上限 → 429/30002 */
    void enqueueTest(Long userId);
}
package com.stellarloft.notification.client;

import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.DigestMailTriggerDto;
import com.stellarloft.mail.api.MailEnqueueResult;
import com.stellarloft.mail.api.MailTriggerDto;

/** 摘要/提及邮件入队契约（迁移期本地声明，后续由 Feign 实现，fail-open 语义保留在实现层）。 */
public interface NotificationMailClient {

    void enqueue(MailTriggerDto trigger);

    void enqueueDigest(DigestMailTriggerDto trigger);

    /**
     * I2 账号安全通知（事务性通道，绕过邮件偏好）：封禁申诉结果专用。
     *
     * @return 入队结果；失败返回 {@code null}（fail-open，调用方只记日志）
     */
    MailEnqueueResult sendAccountNotice(AccountNoticeMailRequest request);
}

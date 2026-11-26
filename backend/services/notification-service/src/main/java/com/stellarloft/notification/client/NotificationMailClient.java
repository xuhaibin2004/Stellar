package com.stellarloft.notification.client;

import com.stellarloft.mail.api.DigestMailTriggerDto;
import com.stellarloft.mail.api.MailTriggerDto;

/** 摘要/提及邮件入队契约（迁移期本地声明，后续由 Feign 实现，fail-open 语义保留在实现层）。 */
public interface NotificationMailClient {

    void enqueue(MailTriggerDto trigger);

    void enqueueDigest(DigestMailTriggerDto trigger);
}

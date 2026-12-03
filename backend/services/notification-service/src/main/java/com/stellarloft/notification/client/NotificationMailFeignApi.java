package com.stellarloft.notification.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.InternalDigestMailTriggerRequest;
import com.stellarloft.mail.api.InternalMailTriggerRequest;
import com.stellarloft.mail.api.MailEnqueueResult;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 通知域邮件入队 Feign 客户端（对接 stellar-mail I3 / I4 内部端点）。
 */
@FeignClient(
        name = "stellar-mail",
        contextId = "notificationMailFeignApi",
        path = "/internal/mails",
        configuration = UserFeignSupportConfig.class)
public interface NotificationMailFeignApi {

    @PostMapping("/notifications")
    ApiResponse<Void> enqueueNotification(@RequestBody InternalMailTriggerRequest request);

    @PostMapping("/digests")
    ApiResponse<Void> enqueueDigest(@RequestBody InternalDigestMailTriggerRequest request);

    /**
     * I2 账号安全通知（事务性通道，绕过邮件偏好与退订）。
     *
     * <p>申诉系统用它发「封禁申诉结果」：被封禁用户无法登录看站内信，
     * 且 SECURITY 通知邮件仍受邮件总开关约束，只有这条通道能保证送达。
     */
    @PostMapping("/account-notice")
    ApiResponse<MailEnqueueResult> sendAccountNotice(@RequestBody AccountNoticeMailRequest request);
}

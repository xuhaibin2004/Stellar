package com.stellarloft.notification.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.mail.api.InternalDigestMailTriggerRequest;
import com.stellarloft.mail.api.InternalMailTriggerRequest;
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
}

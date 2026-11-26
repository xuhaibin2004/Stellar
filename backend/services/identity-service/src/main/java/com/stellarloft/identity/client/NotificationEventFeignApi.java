package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.config.IdentityMailFeignSupportConfig;
import com.stellarloft.notification.api.NotificationEventEnvelope;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 通知事件转发 Feign 客户端：把本服务发布的通知事件投递到 notification 内部端点。
 *
 * <p>调用语义为 fire-and-forget（见 {@code NotificationEventForwarder}）：转发失败只记 warn，
 * 不影响账号主事务。
 */
@FeignClient(
        name = "stellar-notification",
        contextId = "identityNotificationEventFeignApi",
        path = "/internal/notification-events",
        configuration = IdentityMailFeignSupportConfig.class)
public interface NotificationEventFeignApi {

    @PostMapping
    ApiResponse<Boolean> forward(@RequestBody NotificationEventEnvelope envelope);
}

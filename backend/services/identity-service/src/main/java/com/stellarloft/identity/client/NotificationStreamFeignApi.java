package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.config.NotificationStreamFeignSupportConfig;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** notification-service 内部 RPC：关闭某个用户的全部 SSE 连接。 */
@FeignClient(
        name = "stellar-notification",
        contextId = "identityNotificationStreamFeignApi",
        path = "/internal",
        configuration = NotificationStreamFeignSupportConfig.class)
public interface NotificationStreamFeignApi {

    @DeleteMapping("/users/{userId}/stream")
    ApiResponse<Void> disconnect(@PathVariable("userId") Long userId);
}

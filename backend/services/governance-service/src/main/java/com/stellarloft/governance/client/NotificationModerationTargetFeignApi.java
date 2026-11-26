package com.stellarloft.governance.client;

import org.springframework.cloud.openfeign.FeignClient;

/** 通知/私信域（MESSAGE）处置目标 Feign 客户端。 */
@FeignClient(
        name = "stellar-notification",
        contextId = "governanceNotificationTargetFeignApi",
        path = "/internal/moderation/targets",
        configuration = UserFeignSupportConfig.class)
public interface NotificationModerationTargetFeignApi extends ModerationTargetFeignContract {
}

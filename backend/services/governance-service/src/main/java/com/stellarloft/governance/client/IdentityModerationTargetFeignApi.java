package com.stellarloft.governance.client;

import org.springframework.cloud.openfeign.FeignClient;

/** 身份域（USER）处置目标 Feign 客户端。 */
@FeignClient(
        name = "stellar-identity",
        contextId = "governanceIdentityTargetFeignApi",
        path = "/internal/moderation/targets",
        configuration = UserFeignSupportConfig.class)
public interface IdentityModerationTargetFeignApi extends ModerationTargetFeignContract {
}

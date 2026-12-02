package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.config.NotificationFeignSupportConfig;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** 治理服务内部 RPC：账号注销清理公告已读/确认记录（t_announcement_read）。 */
@FeignClient(
        name = "stellar-governance",
        contextId = "identityGovernanceAccountFeignApi",
        path = "/internal",
        configuration = NotificationFeignSupportConfig.class)
public interface GovernanceAccountFeignApi {

    @DeleteMapping("/users/{userId}/announcement-data")
    ApiResponse<Void> purgeAnnouncementData(@PathVariable("userId") Long userId);
}

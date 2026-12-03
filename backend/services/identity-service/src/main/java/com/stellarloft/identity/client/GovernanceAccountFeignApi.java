package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.config.NotificationFeignSupportConfig;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;

/** 治理服务内部 RPC：账号注销清理公告已读/确认记录（t_announcement_read）+ 在途申诉收敛。 */
@FeignClient(
        name = "stellar-governance",
        contextId = "identityGovernanceAccountFeignApi",
        path = "/internal",
        configuration = NotificationFeignSupportConfig.class)
public interface GovernanceAccountFeignApi {

    @DeleteMapping("/users/{userId}/announcement-data")
    ApiResponse<Void> purgeAnnouncementData(@PathVariable("userId") Long userId);

    /** @return 本次收敛的在途申诉条数（幂等：重复调用返回 0） */
    @DeleteMapping("/users/{userId}/appeal-data")
    ApiResponse<Integer> purgeAppealData(@PathVariable("userId") Long userId);
}

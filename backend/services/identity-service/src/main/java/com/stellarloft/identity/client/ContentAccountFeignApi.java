package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.api.AccountExportBundle;
import com.stellarloft.identity.api.ContentPurgeResult;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import com.stellarloft.identity.config.ContentFeignSupportConfig;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

/** content-service 账号数据内部 RPC。 */
@FeignClient(
        name = "stellar-content",
        contextId = "identityContentAccountFeignApi",
        path = "/internal",
        configuration = ContentFeignSupportConfig.class)
public interface ContentAccountFeignApi {

    @GetMapping("/account-export/{userId}")
    ApiResponse<AccountExportBundle> export(@PathVariable("userId") Long userId);

    @DeleteMapping("/users/{userId}/content-data")
    ApiResponse<ContentPurgeResult> purge(@PathVariable("userId") Long userId);

    /** 用户资料投影同步（Outbox relay 专用，X-Event-Id 为消费幂等键） */
    @PostMapping("/user-projections/sync")
    ApiResponse<Void> syncUserProjection(@RequestHeader("X-Event-Id") String eventId,
                                         @RequestBody UserProfileSyncedEvent event);
}

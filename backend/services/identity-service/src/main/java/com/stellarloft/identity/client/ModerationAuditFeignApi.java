package com.stellarloft.identity.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.config.IdentityMailFeignSupportConfig;
import com.stellarloft.moderation.api.AuditRecordRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

/**
 * 身份域写治理审计内部 RPC Feign 客户端。
 */
@FeignClient(
        name = "stellar-governance",
        contextId = "identityModerationAuditFeignApi",
        path = "/internal/moderation",
        configuration = IdentityMailFeignSupportConfig.class)
public interface ModerationAuditFeignApi {

    @PostMapping("/audit")
    ApiResponse<Void> recordAudit(@RequestHeader("X-Event-Id") String eventId,
                                  @RequestBody AuditRecordRequest request);
}

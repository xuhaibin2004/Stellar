package com.stellarloft.content.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.moderation.api.AuditRecordRequest;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

/**
 * 内容域写治理审计内部 RPC Feign 客户端。
 */
@FeignClient(
        name = "stellar-governance",
        contextId = "contentModerationAuditFeignApi",
        path = "/internal/moderation",
        configuration = UserFeignSupportConfig.class)
public interface ModerationAuditFeignApi {

    @PostMapping("/audit")
    ApiResponse<Void> recordAudit(@RequestHeader("X-Event-Id") String eventId,
                                  @RequestBody AuditRecordRequest request);
}

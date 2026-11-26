package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.outbox.InboxGuard;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.moderation.api.AuditRecordRequest;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 治理服务内部 RPC 端点：供 identity / content 服务写入治理审计日志（{@code X-Internal-Token} 鉴权）。
 */
@Hidden
@RestController
@RequestMapping("/internal/moderation")
@RequiredArgsConstructor
public class InternalModerationController {

    private final ModerationLogService moderationLogService;
    private final InboxGuard inboxGuard;

    @PostMapping("/audit")
    public ApiResponse<Void> recordAudit(@RequestBody AuditRecordRequest request,
                                         @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        if (request == null || request.operatorId() == null || request.targetId() == null
                || !StringUtils.hasText(request.action()) || !StringUtils.hasText(request.targetType())) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "审计请求参数不完整");
        }
        inboxGuard.execute("governance-audit", eventId, () ->
                moderationLogService.record(
                        request.operatorId(),
                        request.action(),
                        request.targetType(),
                        request.targetId(),
                        request.detail()));
        return ApiResponse.ok();
    }
}

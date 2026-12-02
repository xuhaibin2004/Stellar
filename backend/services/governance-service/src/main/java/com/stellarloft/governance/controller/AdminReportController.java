package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.BatchResolveReportRequest;
import com.stellarloft.governance.dto.ResolveReportRequest;
import com.stellarloft.governance.service.ReportService;
import com.stellarloft.governance.domain.service.ReportStatus;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台举报队列：MODERATOR / ADMIN。
 * URL 规则与方法级 @PreAuthorize 双重校验（方法级覆盖 URL 规则被误配的情况）。
 */
@Tag(name = "治理-后台举报", description = "审核队列 / 详情 / 处理")
@Validated
@RestController
@RequestMapping("/api/admin/reports")
@PreAuthorize("hasAnyRole('MODERATOR','ADMIN')")
@RequiredArgsConstructor
public class AdminReportController {

    private final ReportService reportService;

    @Operation(summary = "审核队列", description = "status 默认 PENDING，按提交时间升序（先到先审）")
    @GetMapping
    public ApiResponse<PageResult<AdminReportItem>> list(
            @RequestParam(name = "status", defaultValue = "PENDING") String status,
            @RequestParam(name = "targetType", required = false) String targetType,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        if (!ReportStatus.isQueryValue(status)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "status 仅支持 PENDING / ACCEPTED / REJECTED / ALL");
        }
        if (targetType != null && !targetType.isBlank() && !ReportTargetType.isValid(targetType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "targetType 不合法");
        }
        return ApiResponse.ok(reportService.adminPage(status, targetType, page, pageSize));
    }

    @Operation(summary = "举报详情")
    @GetMapping("/{id}")
    public ApiResponse<AdminReportItem> detail(
            @PathVariable("id") @Positive(message = "举报 ID 不合法") Long id) {
        return ApiResponse.ok(reportService.getAdminItem(id));
    }

    @Operation(summary = "处理举报", description = "受理 / 驳回；可选 targetAction 目标处置与同目标 PENDING 自动收敛（convergeSameTarget 默认 true）；已处理 409/20005")
    @PostMapping("/{id}/resolve")
    public ApiResponse<AdminReportItem> resolve(
            @PathVariable("id") @Positive(message = "举报 ID 不合法") Long id,
            @Valid @RequestBody ResolveReportRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(reportService.resolve(currentUser.userId(), id, request));
    }

    @Operation(summary = "批量处理举报", description = "≤50 条统一受理/驳回；批内被前序自动收敛的工单记 CONVERGED 不报 409；被批外抢先的记 CONFLICT")
    @PostMapping("/batch-resolve")
    public ApiResponse<BatchOperationResponse> batchResolve(
            @Valid @RequestBody BatchResolveReportRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(reportService.batchResolve(currentUser.userId(), request));
    }
}
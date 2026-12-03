package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.domain.service.AppealStatus;
import com.stellarloft.governance.domain.service.AppealType;
import com.stellarloft.governance.dto.ResolveAppealRequest;
import com.stellarloft.governance.service.AppealService;
import com.stellarloft.governance.vo.AdminAppealDetailResponse;
import com.stellarloft.governance.vo.AdminAppealItem;
import com.stellarloft.governance.vo.AppealCountsResponse;
import com.stellarloft.moderation.api.ModerationTargetType;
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
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 后台申诉队列：MODERATOR / ADMIN。
 *
 * <p>URL 规则（{@code /api/admin/**} → hasAnyRole）与方法级 {@code @PreAuthorize} 双重校验；
 * 更细的权限（{@code USER_BAN} 仅 ADMIN、禁止自审、原处置人回避）在 Service 层判定——
 * 那需要查申诉人与操作人的实时角色，放在这里会变成 Controller 直连 Feign。
 */
@Tag(name = "治理-后台申诉", description = "申诉队列 / 详情 / 审理")
@Validated
@RestController
@RequestMapping("/api/admin/appeals")
@PreAuthorize("hasAnyRole('MODERATOR','ADMIN')")
@RequiredArgsConstructor
public class AdminAppealController {

    private final AppealService appealService;

    @Operation(summary = "申诉角标", description = "待审总数 + 按类型分组的待审数")
    @GetMapping("/counts")
    public ApiResponse<AppealCountsResponse> counts() {
        return ApiResponse.ok(appealService.counts());
    }

    @Operation(summary = "申诉队列", description = "status 默认 PENDING，按提交时间升序（先到先审）")
    @GetMapping
    public ApiResponse<PageResult<AdminAppealItem>> list(
            @RequestParam(name = "status", defaultValue = "PENDING") String status,
            @RequestParam(name = "appealType", required = false) String appealType,
            @RequestParam(name = "targetType", required = false) String targetType,
            @RequestParam(name = "applicantId", required = false) Long applicantId,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        // 归一化大小写（参照 AdminLogQuery.of）：避免 pending/Pending 等大小写变体被误判非法
        String normalizedStatus = StringUtils.hasText(status) ? status.trim().toUpperCase(Locale.ROOT) : status;
        String normalizedAppealType = StringUtils.hasText(appealType)
                ? appealType.trim().toUpperCase(Locale.ROOT) : null;
        String normalizedTargetType = StringUtils.hasText(targetType)
                ? targetType.trim().toUpperCase(Locale.ROOT) : null;
        if (!AppealStatus.isQueryValue(normalizedStatus)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED,
                    "status 仅支持 PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN / ALL");
        }
        if (normalizedAppealType != null && !AppealType.isValid(normalizedAppealType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "appealType 不合法");
        }
        if (normalizedTargetType != null && !ModerationTargetType.isValid(normalizedTargetType)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "targetType 不合法");
        }
        return ApiResponse.ok(appealService.adminPage(
                normalizedStatus, normalizedAppealType, normalizedTargetType, applicantId, page, pageSize));
    }

    @Operation(summary = "申诉详情", description = "含原治理动作快照、targetGone、ownershipVerified")
    @GetMapping("/{id}")
    public ApiResponse<AdminAppealDetailResponse> detail(
            @PathVariable("id") @Positive(message = "申诉 ID 不合法") Long id) {
        return ApiResponse.ok(appealService.getAdminItem(id));
    }

    @Operation(summary = "审理申诉",
            description = "APPROVE 联动恢复（解封 / 解禁 / 取消隐藏 / 恢复发布）；REJECT 单步驳回；"
                    + "已处理 409/20005；联动恢复失败 500 且工单退回待审")
    @PostMapping("/{id}/resolve")
    public ApiResponse<AdminAppealItem> resolve(
            @PathVariable("id") @Positive(message = "申诉 ID 不合法") Long id,
            @Valid @RequestBody ResolveAppealRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(appealService.resolve(currentUser.userId(), id, request));
    }
}

package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.vo.AdminLogItem;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.moderation.api.ModerationAction;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台操作日志：<b>仅 ADMIN</b>。版主看不到该入口，也调不动该接口。
 * 日志只读，不提供修改与删除。
 */
@Tag(name = "治理-操作日志", description = "审计日志查询（仅管理员）")
@Validated
@RestController
@RequestMapping("/api/admin/logs")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminLogController {

    private final ModerationLogService moderationLogService;

    @Operation(summary = "操作日志", description = "action 支持类别（REPORT/CONTENT/USER）或精确动作名；"
            + "operatorId=0 表示筛选系统自动解除（到期解封/解禁）；按时间倒序")
    @GetMapping
    public ApiResponse<PageResult<AdminLogItem>> list(
            @RequestParam(name = "action", required = false) String action,
            // 0 是「系统自动」的约定 ID（到期解封/解禁由 identity 的定时任务写入），
            // 因此这里必须是 @Min(0) 而不是 @Positive(>0)，否则系统日志筛不出来
            @RequestParam(name = "operatorId", required = false)
            @Min(value = 0, message = "操作人 ID 不合法") Long operatorId,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        if (!ModerationAction.isValidFilter(action)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "action 筛选值不合法");
        }
        return ApiResponse.ok(moderationLogService.adminPage(action, operatorId, page, pageSize));
    }
}
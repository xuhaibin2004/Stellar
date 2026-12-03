package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.remote.ModerationTargetDispatcher;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ModerationTargetHandler.ModerationQueuePage;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetSnapshot;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetOwnership;
import com.stellarloft.moderation.api.TargetFlagRequest;
import com.stellarloft.moderation.api.TargetRejectRequest;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 内容域处置目标内部 RPC 端点（托管 {@code POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT}）：
 * 供治理服务通过 {@code X-Internal-Token} 调用。
 */
@Hidden
@RestController
@RequestMapping("/internal/moderation/targets")
public class InternalModerationTargetController {

    /** 批量后台引用的单次上限（治理批量审核 / 批量处置预检，防止请求体膨胀） */
    static final int MAX_ADMIN_REFS_PER_REQUEST = 200;

    private final ModerationTargetDispatcher dispatcher;

    public InternalModerationTargetController(List<ModerationTargetHandler> handlers) {
        this.dispatcher = new ModerationTargetDispatcher(handlers);
    }

    @GetMapping("/{targetType}/{targetId}/snapshot")
    public ApiResponse<TargetSnapshot> snapshot(@PathVariable String targetType,
                                                @PathVariable Long targetId,
                                                @RequestParam(required = false) Long reporterId) {
        return ApiResponse.ok(dispatcher.of(targetType).snapshot(targetId, reporterId));
    }

    @GetMapping("/{targetType}/{targetId}/admin-ref")
    public ApiResponse<AdminTargetRef> adminRef(@PathVariable String targetType, @PathVariable Long targetId) {
        return ApiResponse.ok(dispatcher.of(targetType).adminRef(targetId));
    }

    @Operation(summary = "含软删行的目标归属",
            description = "申诉取证专用：绕过 @TableLogic 读取已删除内容，只返回作者与是否已删除；物理不存在 404")
    @GetMapping("/{targetType}/{targetId}/ownership")
    public ApiResponse<TargetOwnership> ownership(@PathVariable String targetType, @PathVariable Long targetId) {
        TargetOwnership ownership = dispatcher.of(targetType).ownership(targetId);
        if (ownership == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "目标不存在");
        }
        return ApiResponse.ok(ownership);
    }

    @Operation(summary = "批量后台引用", description = "治理批量审核 / 批量处置的 O(1) 批量预检；已删除 / 不存在的目标不进结果 Map")
    @PostMapping("/{targetType}/admin-refs")
    public ApiResponse<Map<Long, AdminTargetRef>> adminRefs(@PathVariable("targetType") String targetType,
                                                            @RequestBody Collection<Long> targetIds) {
        if (targetIds == null || targetIds.isEmpty() || targetIds.size() > MAX_ADMIN_REFS_PER_REQUEST) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "单次最多查询 200 个目标");
        }
        return ApiResponse.ok(dispatcher.of(targetType).adminRefs(targetIds));
    }

    @PostMapping("/{targetType}/{targetId}/flag")
    public ApiResponse<AdminTargetRef> applyFlag(@PathVariable String targetType,
                                                 @PathVariable Long targetId,
                                                 @RequestBody TargetFlagRequest request) {
        return ApiResponse.ok(dispatcher.of(targetType).applyFlag(targetId, request.flag(), request.value()));
    }

    @DeleteMapping("/{targetType}/{targetId}")
    public ApiResponse<Void> delete(@PathVariable String targetType, @PathVariable Long targetId) {
        dispatcher.of(targetType).delete(targetId);
        return ApiResponse.ok();
    }

    @GetMapping("/{targetType}/reviews/page")
    public ApiResponse<ModerationQueuePage> reviewPage(@PathVariable String targetType,
                                                       @RequestParam(defaultValue = "1") int page,
                                                       @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(dispatcher.of(targetType).reviewPage(page, pageSize));
    }

    @GetMapping("/{targetType}/reviews/pending-count")
    public ApiResponse<Integer> countPendingReview(@PathVariable String targetType) {
        return ApiResponse.ok(dispatcher.of(targetType).countPendingReview());
    }

    @PostMapping("/{targetType}/{targetId}/reviews/approve")
    public ApiResponse<AdminTargetRef> approve(@PathVariable String targetType, @PathVariable Long targetId) {
        return ApiResponse.ok(dispatcher.of(targetType).approve(targetId));
    }

    @PostMapping("/{targetType}/{targetId}/reviews/reject")
    public ApiResponse<AdminTargetRef> reject(@PathVariable String targetType,
                                              @PathVariable Long targetId,
                                              @RequestBody TargetRejectRequest request) {
        return ApiResponse.ok(dispatcher.of(targetType).reject(targetId,
                request == null ? null : request.note()));
    }

    @Operation(summary = "申诉通过后恢复发布", description = "仅允许 REJECTED -> PUBLISHED；已 PUBLISHED 幂等返回，其他状态 409")
    @PostMapping("/{targetType}/{targetId}/appeal-approve")
    public ApiResponse<AdminTargetRef> appealApprove(@PathVariable String targetType,
                                                     @PathVariable Long targetId) {
        return ApiResponse.ok(dispatcher.of(targetType).approveRejected(targetId));
    }
}

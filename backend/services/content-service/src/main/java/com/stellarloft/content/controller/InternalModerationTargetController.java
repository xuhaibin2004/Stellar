package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.remote.ModerationTargetDispatcher;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ModerationTargetHandler.ModerationQueuePage;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetSnapshot;
import com.stellarloft.moderation.api.TargetFlagRequest;
import com.stellarloft.moderation.api.TargetRejectRequest;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 内容域处置目标内部 RPC 端点（托管 {@code POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT}）：
 * 供治理服务通过 {@code X-Internal-Token} 调用。
 */
@Hidden
@RestController
@RequestMapping("/internal/moderation/targets")
public class InternalModerationTargetController {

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
}

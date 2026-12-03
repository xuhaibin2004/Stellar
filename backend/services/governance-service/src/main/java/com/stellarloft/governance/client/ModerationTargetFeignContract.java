package com.stellarloft.governance.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ModerationTargetHandler.ModerationQueuePage;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetSnapshot;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetOwnership;
import com.stellarloft.moderation.api.TargetFlagRequest;
import com.stellarloft.moderation.api.TargetRejectRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Collection;
import java.util.Map;

/**
 * 下游领域服务 {@code /internal/moderation/targets} 统一 Feign 契约。
 */
public interface ModerationTargetFeignContract {

    @GetMapping("/{targetType}/{targetId}/snapshot")
    ApiResponse<TargetSnapshot> snapshot(@PathVariable("targetType") String targetType,
                                         @PathVariable("targetId") Long targetId,
                                         @RequestParam(value = "reporterId", required = false) Long reporterId);

    @GetMapping("/{targetType}/{targetId}/admin-ref")
    ApiResponse<AdminTargetRef> adminRef(@PathVariable("targetType") String targetType,
                                         @PathVariable("targetId") Long targetId);

    /** 批量后台引用（治理运营轮次新增）：一次 RPC 返回多个目标，缺失键 = 目标已不存在 */
    @PostMapping("/{targetType}/admin-refs")
    ApiResponse<Map<Long, AdminTargetRef>> adminRefs(@PathVariable("targetType") String targetType,
                                                     @RequestBody Collection<Long> targetIds);

    /**
     * 含软删行的目标归属（申诉取证专用）：绕过 {@code @TableLogic}，
     * 目标物理不存在时远端返回 20004 / 404。
     */
    @GetMapping("/{targetType}/{targetId}/ownership")
    ApiResponse<TargetOwnership> ownership(@PathVariable("targetType") String targetType,
                                           @PathVariable("targetId") Long targetId);

    @PostMapping("/{targetType}/{targetId}/flag")
    ApiResponse<AdminTargetRef> applyFlag(@PathVariable("targetType") String targetType,
                                          @PathVariable("targetId") Long targetId,
                                          @RequestBody TargetFlagRequest request);

    @DeleteMapping("/{targetType}/{targetId}")
    ApiResponse<Void> delete(@PathVariable("targetType") String targetType,
                             @PathVariable("targetId") Long targetId);

    @GetMapping("/{targetType}/reviews/page")
    ApiResponse<ModerationQueuePage> reviewPage(@PathVariable("targetType") String targetType,
                                                @RequestParam("page") int page,
                                                @RequestParam("pageSize") int pageSize);

    @GetMapping("/{targetType}/reviews/pending-count")
    ApiResponse<Integer> countPendingReview(@PathVariable("targetType") String targetType);

    @PostMapping("/{targetType}/{targetId}/reviews/approve")
    ApiResponse<AdminTargetRef> approve(@PathVariable("targetType") String targetType,
                                        @PathVariable("targetId") Long targetId);

    @PostMapping("/{targetType}/{targetId}/reviews/reject")
    ApiResponse<AdminTargetRef> reject(@PathVariable("targetType") String targetType,
                                       @PathVariable("targetId") Long targetId,
                                       @RequestBody TargetRejectRequest request);

    /**
     * 申诉通过后恢复发布（仅 post / question / answer 支持）：远端仅允许
     * {@code REJECTED → PUBLISHED}，已 {@code PUBLISHED} 幂等返回，其他状态 409。
     *
     * <p>路径与 {@code /reviews/approve} 刻意分开：审核通过是 {@code PENDING_REVIEW → PUBLISHED}，
     * 申诉恢复是 {@code REJECTED → PUBLISHED}，两者的前置状态校验与计数口径完全不同。
     */
    @PostMapping("/{targetType}/{targetId}/appeal-approve")
    ApiResponse<AdminTargetRef> appealApprove(@PathVariable("targetType") String targetType,
                                              @PathVariable("targetId") Long targetId);
}

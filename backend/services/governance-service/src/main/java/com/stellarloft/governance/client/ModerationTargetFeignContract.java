package com.stellarloft.governance.client;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.moderation.api.ModerationTargetHandler.AdminTargetRef;
import com.stellarloft.moderation.api.ModerationTargetHandler.ModerationQueuePage;
import com.stellarloft.moderation.api.ModerationTargetHandler.TargetSnapshot;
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
}

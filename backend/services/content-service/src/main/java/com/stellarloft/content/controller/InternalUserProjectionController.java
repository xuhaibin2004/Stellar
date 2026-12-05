package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.outbox.InboxGuard;
import com.stellarloft.content.service.ContentUserProjectionService;
import com.stellarloft.content.service.UserProjectionBackfillService;
import com.stellarloft.content.vo.UserProjectionView;
import com.stellarloft.identity.api.UserProfileSyncedEvent;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 用户投影内部接口（identity 专用，网关不暴露）。
 *
 * <p>鉴权只有 {@code X-Internal-Token}；{@code X-Event-Id} 用于消费幂等。
 */
@Tag(name = "内部-用户投影", description = "identity 事件同步（X-Internal-Token）")
@RestController
@RequestMapping("/internal/user-projections")
@RequiredArgsConstructor
public class InternalUserProjectionController {

    private final ContentUserProjectionService projectionService;
    private final UserProjectionBackfillService backfillService;
    private final InboxGuard inboxGuard;

    @Operation(summary = "同步单条用户投影（幂等 + version 单调）")
    @PostMapping("/sync")
    public ApiResponse<Void> sync(@RequestBody UserProfileSyncedEvent event,
                                  @RequestHeader(value = "X-Event-Id", required = false) String eventId) {
        inboxGuard.execute("content", eventId, () -> projectionService.apply(event));
        return ApiResponse.ok();
    }

    @Operation(summary = "全量回填投影（运维：切库后初始化，可重复执行）")
    @PostMapping("/backfill")
    public ApiResponse<Integer> backfill(@RequestParam(defaultValue = "500") int batchSize) {
        return ApiResponse.ok(backfillService.backfill(batchSize));
    }

    @Operation(summary = "投影快照（运维对账用，最多 1000 行）")
    @GetMapping("/snapshot")
    public ApiResponse<List<UserProjectionView>> snapshot(
            @RequestParam(defaultValue = "500") int limit) {
        return ApiResponse.ok(projectionService.snapshot(limit));
    }
}

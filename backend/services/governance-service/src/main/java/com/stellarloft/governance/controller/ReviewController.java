package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.dto.BatchReviewRequest;
import com.stellarloft.governance.vo.ModerationResultResponse;
import com.stellarloft.governance.service.ReviewCounts;
import com.stellarloft.governance.vo.ReviewQueueItem;
import com.stellarloft.governance.dto.ReviewResolveRequest;
import com.stellarloft.governance.service.ReviewService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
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
 * 先审后发审核队列：MODERATOR / ADMIN。
 * 三个队列按内容类型分页（不做跨表 UNION 合并分页）；通过可选备注、驳回必填原因。
 * URL 规则（/api/admin/**）与方法级 @PreAuthorize 双重校验。
 *
 * <p>这里只做「第一道」入口拦截：JWT 里的角色可能已经陈旧（最长一个 access token 生命周期），
 * 真正的审核权限由 {@code ReviewService} 用 identity 的实时查库结果复核，控制器不再透传 role。
 */
@Tag(name = "审核-先审后发", description = "待审数量 / 三个队列 / 通过与驳回")
@Validated
@RestController
@RequestMapping("/api/admin/reviews")
@PreAuthorize("hasAnyRole('MODERATOR','ADMIN')")
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewService reviewService;

    @Operation(summary = "待审数量", description = "帖子 / 问题 / 回答三个队列的角标")
    @GetMapping("/counts")
    public ApiResponse<ReviewCounts> counts() {
        return ApiResponse.ok(reviewService.counts());
    }

    @Operation(summary = "待审帖子队列", description = "按提交时间升序（先提交先审）")
    @GetMapping("/posts")
    public ApiResponse<PageResult<ReviewQueueItem>> posts(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(reviewService.page("POST", page, pageSize));
    }

    @Operation(summary = "待审问题队列", description = "按提交时间升序")
    @GetMapping("/questions")
    public ApiResponse<PageResult<ReviewQueueItem>> questions(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(reviewService.page("QUESTION", page, pageSize));
    }

    @Operation(summary = "待审回答队列", description = "title 为所属问题标题，excerpt 为回答正文前 120 字")
    @GetMapping("/answers")
    public ApiResponse<PageResult<ReviewQueueItem>> answers(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize) {
        return ApiResponse.ok(reviewService.page("ANSWER", page, pageSize));
    }

    @Operation(summary = "通过待审帖子", description = "可选备注（≤255）；版主只能审核 USER 作者；审自己 → 400")
    @PostMapping("/posts/{id}/approve")
    public ApiResponse<ModerationResultResponse> approvePost(
            @PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
            @Valid @RequestBody(required = false) ReviewResolveRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(reviewService.approve("POST", id, currentUser.userId(), request == null ? null : request.note()));
    }

    @Operation(summary = "驳回待审帖子", description = "原因必填 1-255 字，作者可见")
    @PostMapping("/posts/{id}/reject")
    public ApiResponse<ModerationResultResponse> rejectPost(
            @PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
            @Valid @RequestBody(required = false) ReviewResolveRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(reviewService.reject("POST", id, currentUser.userId(), request == null ? null : request.note()));
    }

    @Operation(summary = "通过待审问题", description = "可选备注（≤255）")
    @PostMapping("/questions/{id}/approve")
    public ApiResponse<ModerationResultResponse> approveQuestion(
            @PathVariable("id") @Positive(message = "问题 ID 不合法") Long id,
            @Valid @RequestBody(required = false) ReviewResolveRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(reviewService.approve("QUESTION", id, currentUser.userId(), request == null ? null : request.note()));
    }

    @Operation(summary = "驳回待审问题", description = "原因必填 1-255 字，提问者可见")
    @PostMapping("/questions/{id}/reject")
    public ApiResponse<ModerationResultResponse> rejectQuestion(
            @PathVariable("id") @Positive(message = "问题 ID 不合法") Long id,
            @Valid @RequestBody(required = false) ReviewResolveRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(reviewService.reject("QUESTION", id, currentUser.userId(), request == null ? null : request.note()));
    }

    @Operation(summary = "通过待审回答", description = "可选备注（≤255）；通过后补发「有人回答了你的问题」通知")
    @PostMapping("/answers/{id}/approve")
    public ApiResponse<ModerationResultResponse> approveAnswer(
            @PathVariable("id") @Positive(message = "回答 ID 不合法") Long id,
            @Valid @RequestBody(required = false) ReviewResolveRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(reviewService.approve("ANSWER", id, currentUser.userId(), request == null ? null : request.note()));
    }

    @Operation(summary = "驳回待审回答", description = "原因必填 1-255 字，回答者可见")
    @PostMapping("/answers/{id}/reject")
    public ApiResponse<ModerationResultResponse> rejectAnswer(
            @PathVariable("id") @Positive(message = "回答 ID 不合法") Long id,
            @Valid @RequestBody(required = false) ReviewResolveRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(reviewService.reject("ANSWER", id, currentUser.userId(), request == null ? null : request.note()));
    }

    @Operation(summary = "批量审核", description = "≤50 个 POST / QUESTION / ANSWER；逐项独立落审计，失败项不影响同批；版主越权项精确记 FAILED")
    @PostMapping("/batch")
    public ApiResponse<BatchOperationResponse> batch(
            @Valid @RequestBody BatchReviewRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(reviewService.batchReview(currentUser.userId(), request));
    }
}
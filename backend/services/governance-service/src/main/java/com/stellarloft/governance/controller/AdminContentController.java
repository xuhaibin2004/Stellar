package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.governance.dto.BatchModerationRequest;
import com.stellarloft.governance.dto.BatchOperationResponse;
import com.stellarloft.governance.vo.ModerationResultResponse;
import com.stellarloft.governance.service.ModerationService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台内容管理：各类处置（MODERATOR / ADMIN）。
 * 列表端点已迁至 {@code content.admin.AdminContentListController}（同 @Tag 自动合并分组）。
 */
@Tag(name = "治理-后台内容", description = "内容列表 / 置顶 / 加精 / 隐藏 / 锁定 / 删除 / 批量处置")
@Validated
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasAnyRole('MODERATOR','ADMIN')")
@RequiredArgsConstructor
public class AdminContentController {

    private final ModerationService moderationService;

    // ===== 帖子处置 =====

    @Operation(summary = "帖子置顶")
    @PostMapping("/posts/{id}/pin")
    public ApiResponse<ModerationResultResponse> pinPost(@PathVariable("id") @Positive Long id,
                                                         @RequestParam(required = false) @Size(max = 500) String reason,
                                                         @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.pinPost(currentUser.userId(), id, true, reason));
    }

    @Operation(summary = "帖子取消置顶")
    @DeleteMapping("/posts/{id}/pin")
    public ApiResponse<ModerationResultResponse> unpinPost(@PathVariable("id") @Positive Long id,
                                                           @RequestParam(required = false) @Size(max = 500) String reason,
                                                           @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.pinPost(currentUser.userId(), id, false, reason));
    }

    @Operation(summary = "帖子加精")
    @PostMapping("/posts/{id}/feature")
    public ApiResponse<ModerationResultResponse> featurePost(@PathVariable("id") @Positive Long id,
                                                             @RequestParam(required = false) @Size(max = 500) String reason,
                                                             @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.featurePost(currentUser.userId(), id, true, reason));
    }

    @Operation(summary = "帖子取消加精")
    @DeleteMapping("/posts/{id}/feature")
    public ApiResponse<ModerationResultResponse> unfeaturePost(@PathVariable("id") @Positive Long id,
                                                               @RequestParam(required = false) @Size(max = 500) String reason,
                                                               @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.featurePost(currentUser.userId(), id, false, reason));
    }

    @Operation(summary = "帖子隐藏", description = "只改可见性，不改计数；隐藏后对所有非管理员 404")
    @PostMapping("/posts/{id}/hide")
    public ApiResponse<ModerationResultResponse> hidePost(@PathVariable("id") @Positive Long id,
                                                          @RequestParam(required = false) @Size(max = 500) String reason,
                                                          @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.hidePost(currentUser.userId(), id, true, reason));
    }

    @Operation(summary = "帖子恢复显示")
    @DeleteMapping("/posts/{id}/hide")
    public ApiResponse<ModerationResultResponse> unhidePost(@PathVariable("id") @Positive Long id,
                                                            @RequestParam(required = false) @Size(max = 500) String reason,
                                                            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.hidePost(currentUser.userId(), id, false, reason));
    }

    @Operation(summary = "帖子锁定", description = "锁定后禁止新评论，已有评论保留")
    @PostMapping("/posts/{id}/lock")
    public ApiResponse<ModerationResultResponse> lockPost(@PathVariable("id") @Positive Long id,
                                                          @RequestParam(required = false) @Size(max = 500) String reason,
                                                          @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.lockPost(currentUser.userId(), id, true, reason));
    }

    @Operation(summary = "帖子解锁")
    @DeleteMapping("/posts/{id}/lock")
    public ApiResponse<ModerationResultResponse> unlockPost(@PathVariable("id") @Positive Long id,
                                                            @RequestParam(required = false) @Size(max = 500) String reason,
                                                            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.lockPost(currentUser.userId(), id, false, reason));
    }

    @Operation(summary = "帖子删除", description = "软删；PUBLISHED/HIDDEN 都扣作者/板块/标签计数")
    @DeleteMapping("/posts/{id}")
    public ResponseEntity<Void> deletePost(@PathVariable("id") @Positive Long id,
                                           @RequestParam(required = false) @Size(max = 500) String reason,
                                           @AuthenticationPrincipal AuthPrincipal currentUser) {
        moderationService.deletePost(currentUser.userId(), id, reason);
        return ResponseEntity.noContent().build();
    }

    // ===== 问题处置 =====

    @Operation(summary = "问题置顶")
    @PostMapping("/questions/{id}/pin")
    public ApiResponse<ModerationResultResponse> pinQuestion(@PathVariable("id") @Positive Long id,
                                                             @RequestParam(required = false) @Size(max = 500) String reason,
                                                             @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.pinQuestion(currentUser.userId(), id, true, reason));
    }

    @Operation(summary = "问题取消置顶")
    @DeleteMapping("/questions/{id}/pin")
    public ApiResponse<ModerationResultResponse> unpinQuestion(@PathVariable("id") @Positive Long id,
                                                               @RequestParam(required = false) @Size(max = 500) String reason,
                                                               @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.pinQuestion(currentUser.userId(), id, false, reason));
    }

    @Operation(summary = "问题加精")
    @PostMapping("/questions/{id}/feature")
    public ApiResponse<ModerationResultResponse> featureQuestion(@PathVariable("id") @Positive Long id,
                                                                 @RequestParam(required = false) @Size(max = 500) String reason,
                                                                 @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.featureQuestion(currentUser.userId(), id, true, reason));
    }

    @Operation(summary = "问题取消加精")
    @DeleteMapping("/questions/{id}/feature")
    public ApiResponse<ModerationResultResponse> unfeatureQuestion(@PathVariable("id") @Positive Long id,
                                                                   @RequestParam(required = false) @Size(max = 500) String reason,
                                                                   @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.featureQuestion(currentUser.userId(), id, false, reason));
    }

    @Operation(summary = "问题隐藏")
    @PostMapping("/questions/{id}/hide")
    public ApiResponse<ModerationResultResponse> hideQuestion(@PathVariable("id") @Positive Long id,
                                                              @RequestParam(required = false) @Size(max = 500) String reason,
                                                              @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.hideQuestion(currentUser.userId(), id, true, reason));
    }

    @Operation(summary = "问题恢复显示")
    @DeleteMapping("/questions/{id}/hide")
    public ApiResponse<ModerationResultResponse> unhideQuestion(@PathVariable("id") @Positive Long id,
                                                                @RequestParam(required = false) @Size(max = 500) String reason,
                                                                @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.hideQuestion(currentUser.userId(), id, false, reason));
    }

    @Operation(summary = "问题锁定", description = "锁定后禁止新回答，已有回答保留")
    @PostMapping("/questions/{id}/lock")
    public ApiResponse<ModerationResultResponse> lockQuestion(@PathVariable("id") @Positive Long id,
                                                              @RequestParam(required = false) @Size(max = 500) String reason,
                                                              @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.lockQuestion(currentUser.userId(), id, true, reason));
    }

    @Operation(summary = "问题解锁")
    @DeleteMapping("/questions/{id}/lock")
    public ApiResponse<ModerationResultResponse> unlockQuestion(@PathVariable("id") @Positive Long id,
                                                                @RequestParam(required = false) @Size(max = 500) String reason,
                                                                @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.lockQuestion(currentUser.userId(), id, false, reason));
    }

    @Operation(summary = "问题删除", description = "级联删除回答并按作者扣减回答数")
    @DeleteMapping("/questions/{id}")
    public ResponseEntity<Void> deleteQuestion(@PathVariable("id") @Positive Long id,
                                               @RequestParam(required = false) @Size(max = 500) String reason,
                                               @AuthenticationPrincipal AuthPrincipal currentUser) {
        moderationService.deleteQuestion(currentUser.userId(), id, reason);
        return ResponseEntity.noContent().build();
    }

    // ===== 回答与评论 =====

    @Operation(summary = "回答隐藏", description = "问题可见回答数 -1、热度 -20；回答者历史回答数不变")
    @PostMapping("/answers/{id}/hide")
    public ApiResponse<ModerationResultResponse> hideAnswer(@PathVariable("id") @Positive Long id,
                                                            @RequestParam(required = false) @Size(max = 500) String reason,
                                                            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.hideAnswer(currentUser.userId(), id, true, reason));
    }

    @Operation(summary = "回答恢复显示")
    @DeleteMapping("/answers/{id}/hide")
    public ApiResponse<ModerationResultResponse> unhideAnswer(@PathVariable("id") @Positive Long id,
                                                              @RequestParam(required = false) @Size(max = 500) String reason,
                                                              @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.hideAnswer(currentUser.userId(), id, false, reason));
    }

    @Operation(summary = "回答删除", description = "隐藏态删除只扣回答者历史回答数")
    @DeleteMapping("/answers/{id}")
    public ResponseEntity<Void> deleteAnswer(@PathVariable("id") @Positive Long id,
                                             @RequestParam(required = false) @Size(max = 500) String reason,
                                             @AuthenticationPrincipal AuthPrincipal currentUser) {
        moderationService.deleteAnswer(currentUser.userId(), id, reason);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "评论删除", description = "沿用「1 + 回复数」级联与计数口径")
    @DeleteMapping("/comments/{id}")
    public ResponseEntity<Void> deleteComment(@PathVariable("id") @Positive Long id,
                                              @RequestParam(required = false) @Size(max = 500) String reason,
                                              @AuthenticationPrincipal AuthPrincipal currentUser) {
        moderationService.deleteComment(currentUser.userId(), id, reason);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "回答评论删除",
            description = "与作者删除同口径：删顶级评论级联删其回复，并按「1 + 回复数」扣减回答评论数")
    @DeleteMapping("/answer-comments/{id}")
    public ResponseEntity<Void> deleteAnswerComment(@PathVariable("id") @Positive Long id,
                                                    @RequestParam(required = false) @Size(max = 500) String reason,
                                                    @AuthenticationPrincipal AuthPrincipal currentUser) {
        moderationService.deleteAnswerComment(currentUser.userId(), id, reason);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "问题评论删除",
            description = "沿用「1 + 回复数」级联与计数口径；写审计")
    @DeleteMapping("/question-comments/{id}")
    public ResponseEntity<Void> deleteQuestionComment(@PathVariable("id") @Positive Long id,
                                                      @RequestParam(required = false) @Size(max = 500) String reason,
                                                      @AuthenticationPrincipal AuthPrincipal currentUser) {
        moderationService.deleteQuestionComment(currentUser.userId(), id, reason);
        return ResponseEntity.noContent().build();
    }

    // ===== 批量处置（治理运营轮次新增） =====

    /**
     * 批量内容处置。路径是治理服务的精确端点：网关 order 4 以 {@code /api/admin/content/batch}
     * 精确路径先行（先于内容服务 order 5 的 {@code /api/admin/content/**} 列表路由），勿改归属。
     * 权限沿用类级 {@code @PreAuthorize}（与 {@code AdminReportController#batchResolve} 同口径）。
     */
    @Operation(summary = "批量内容处置",
            description = "≤50 个目标一次提交；能力矩阵 fail-fast（ANSWER 仅 HIDE/UNHIDE/DELETE，三类 COMMENT 仅 DELETE）；"
                    + "逐项返回 RESOLVED / CONVERGED / CONFLICT / FAILED")
    @PostMapping("/content/batch")
    public ApiResponse<BatchOperationResponse> batchModerate(
            @Valid @RequestBody BatchModerationRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(moderationService.batchModerate(currentUser.userId(), request));
    }
}

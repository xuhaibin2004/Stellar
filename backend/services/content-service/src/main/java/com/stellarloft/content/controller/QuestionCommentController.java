package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.dto.QuestionCommentCreateRequest;
import com.stellarloft.content.vo.QuestionCommentView;
import com.stellarloft.content.service.QuestionCommentService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.content.config.SecurityConfig;

/**
 * 问题评论接口：发表 / 列表 / 展开回复 / 删除。
 *
 * <p>路径分属 /api/questions/... 与 /api/question-comments/... 两个前缀，因此类级只映射到 /api
 * （与回答评论控制器同构）。Controller 只做参数校验与组装，业务规则在 QuestionCommentService。
 *
 * <p>鉴权：GET 两条游客可读（SecurityConfig 显式放行），POST / DELETE 需登录。
 */
@Slf4j
@Tag(name = "问答-问题评论", description = "两级问题评论 / 分页 / 删除")
@Validated
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class QuestionCommentController {

    private final QuestionCommentService questionCommentService;

    @Operation(summary = "发表问题评论或回复",
            description = "需登录；问题须已发布且未锁定；1 分钟最多 5 条（三类评论共享）；parentId 必须属于同一问题；返回 201")
    @PostMapping("/questions/{questionId}/comments")
    public ResponseEntity<ApiResponse<QuestionCommentView>> create(
            @PathVariable("questionId") @Positive(message = "问题 ID 不合法") Long questionId,
            @Valid @RequestBody QuestionCommentCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        QuestionCommentView view = questionCommentService.create(questionId, currentUser.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    @Operation(summary = "问题评论列表（游客）",
            description = "仅顶级评论分页；每条带 replyCount 与前 3 条回复；sort=oldest（默认）/ newest / score（得分降序 + 时间升序，第二十三轮新增）")
    @GetMapping("/questions/{questionId}/comments")
    public ApiResponse<PageResult<QuestionCommentView>> list(
            @PathVariable("questionId") @Positive(message = "问题 ID 不合法") Long questionId,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @RequestParam(name = "sort", defaultValue = "oldest")
            @Pattern(regexp = "oldest|newest|score", message = "sort 仅支持 oldest / newest / score") String sort,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        Long viewerId = currentUser == null ? null : currentUser.userId();
        return ApiResponse.ok(questionCommentService.pageRootComments(questionId, page, pageSize, sort, viewerId));
    }

    @Operation(summary = "展开某条顶级评论的回复（游客）",
            description = "created_at 升序；传入回复 ID → 20004；用于「加载更多」分页追加")
    @GetMapping("/question-comments/{rootId}/replies")
    public ApiResponse<PageResult<QuestionCommentView>> replies(
            @PathVariable("rootId") @Positive(message = "评论 ID 不合法") Long rootId,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        Long viewerId = currentUser == null ? null : currentUser.userId();
        return ApiResponse.ok(questionCommentService.pageReplies(rootId, page, pageSize, viewerId));
    }

    @Operation(summary = "删除问题评论",
            description = "评论作者或提问者；顶级评论级联删除其下回复并按「1 + 回复数」扣减计数；204")
    @DeleteMapping("/question-comments/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
                                       @AuthenticationPrincipal AuthPrincipal currentUser) {
        questionCommentService.delete(id, currentUser.userId());
        return ResponseEntity.noContent().build();
    }
}

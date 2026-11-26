package com.stellarloft.content.controller;

import com.stellarloft.content.dto.CommentCreateRequest;
import com.stellarloft.content.vo.CommentView;
import com.stellarloft.content.service.CommentService;
import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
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

/**
 * 评论接口：发表 / 列表 / 展开回复 / 删除。
 *
 * <p>路径分属 /api/posts/... 与 /api/comments/... 两个前缀，因此类级只映射到 /api。
 * Controller 只做参数校验与组装，业务规则在 CommentService。
 */
@Slf4j
@Tag(name = "评论", description = "两级评论（顶级 + 回复）/ 分页 / 删除")
@Validated
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class CommentController {

    private final CommentService commentService;

    @Operation(summary = "发表评论或回复", description = "需登录；帖子必须已发布；1 分钟最多 5 条；返回 201")
    @PostMapping("/posts/{postId}/comments")
    public ResponseEntity<ApiResponse<CommentView>> create(
            @PathVariable("postId") @Positive(message = "帖子 ID 不合法") Long postId,
            @Valid @RequestBody CommentCreateRequest request,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        CommentView view = commentService.create(postId, currentUser.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(view));
    }

    @Operation(summary = "帖子评论列表（游客）",
            description = "仅顶级评论分页；每条带 replyCount 与前 3 条回复；sort=oldest（默认）/ newest / score（得分降序 + 时间升序，第二十三轮新增）")
    @GetMapping("/posts/{postId}/comments")
    public ApiResponse<PageResult<CommentView>> list(
            @PathVariable("postId") @Positive(message = "帖子 ID 不合法") Long postId,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @RequestParam(name = "sort", defaultValue = "oldest")
            @Pattern(regexp = "oldest|newest|score", message = "sort 仅支持 oldest / newest / score") String sort,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        Long viewerId = currentUser == null ? null : currentUser.userId();
        return ApiResponse.ok(commentService.pageRootComments(postId, page, pageSize, sort, viewerId));
    }

    @Operation(summary = "展开某条顶级评论的回复（游客）", description = "created_at 升序；用于「加载更多」分页追加")
    @GetMapping("/comments/{rootId}/replies")
    public ApiResponse<PageResult<CommentView>> replies(
            @PathVariable("rootId") @Positive(message = "评论 ID 不合法") Long rootId,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        Long viewerId = currentUser == null ? null : currentUser.userId();
        return ApiResponse.ok(commentService.pageReplies(rootId, page, pageSize, viewerId));
    }

    @Operation(summary = "删除评论", description = "评论作者或帖子作者；顶级评论级联删除其下回复；204")
    @DeleteMapping("/comments/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") @Positive(message = "评论 ID 不合法") Long id,
                                       @AuthenticationPrincipal AuthPrincipal currentUser) {
        commentService.delete(id, currentUser.userId());
        return ResponseEntity.noContent().build();
    }
}
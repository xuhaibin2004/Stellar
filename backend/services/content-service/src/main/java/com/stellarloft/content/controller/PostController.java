package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.util.IpUtils;
import com.stellarloft.content.dto.PostCreateRequest;
import com.stellarloft.content.vo.PostDetailResponse;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.dto.PostUpdateRequest;
import com.stellarloft.content.service.PostService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 帖子接口（读 + 写）。
 * Controller 只做参数校验与组装；作者校验、状态机与计数在 PostService。
 * 注意：/mine 必须声明在 /{id} 之前语义（Spring MVC 字面量优先），安全规则同样先具体后通配。
 */
@Slf4j
@Tag(name = "帖子", description = "发帖 / 草稿 / 发布 / 删除 / 列表 / 详情")
@Validated
@RestController
@RequestMapping("/api/posts")
@RequiredArgsConstructor
public class PostController {

    private final PostService postService;

    // ===== 读路径 =====

    @Operation(summary = "帖子列表（游客）",
            description = "仅已发布；支持板块/标签/作者过滤与关键词搜索（标题 + 正文）；sort=latest|hot；"
                    + "following=true 只看关注的人（需登录，未登录返回 401）；"
                    + "followingTags=true 只看我关注标签的帖子（需登录，与 following 互斥）")
    @GetMapping
    public ApiResponse<PageResult<PostListItemResponse>> list(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @RequestParam(name = "boardId", required = false)
            @Positive(message = "boardId 不合法") Long boardId,
            @RequestParam(name = "tagId", required = false)
            @Positive(message = "tagId 不合法") Long tagId,
            @RequestParam(name = "authorId", required = false)
            @Positive(message = "authorId 不合法") Long authorId,
            @RequestParam(name = "keyword", required = false)
            @Size(max = 50, message = "关键词最多 50 个字符") String keyword,
            @RequestParam(name = "sort", defaultValue = "latest")
            @Pattern(regexp = "latest|hot", message = "sort 仅支持 latest / hot") String sort,
            @RequestParam(name = "following", defaultValue = "false") boolean following,
            @RequestParam(name = "followingTags", defaultValue = "false") boolean followingTags,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        // following / followingTags 的登录校验与互斥校验都在 Service 层强制（查询参数无法被 Security 规则拦截）
        return ApiResponse.ok(postService.pagePublished(page, pageSize, boardId, tagId, authorId, keyword, sort,
                following, followingTags, currentUser == null ? null : currentUser.userId()));
    }

    @Operation(summary = "我的帖子（含草稿/待审/未通过）",
            description = "需登录；status=ALL|DRAFT|PENDING|REJECTED|PUBLISHED（默认 ALL），按 updated_at 降序")
    @GetMapping("/mine")
    public ApiResponse<PageResult<PostListItemResponse>> mine(
            @RequestParam(name = "status", defaultValue = "ALL")
            @Pattern(regexp = "ALL|DRAFT|PENDING|REJECTED|PUBLISHED",
                    message = "status 仅支持 ALL / DRAFT / PENDING / REJECTED / PUBLISHED") String status,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(postService.pageMine(currentUser.userId(), status, page, pageSize));
    }

    @Operation(summary = "帖子详情（游客）",
            description = "已发布帖任何人可见，浏览按「帖 + 查看者 + 自然日」去重后 +1；草稿仅作者可见，他人返回 404")
    @GetMapping("/{id}")
    public ApiResponse<PostDetailResponse> detail(@PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
                                                  @AuthenticationPrincipal AuthPrincipal currentUser,
                                                  HttpServletRequest request) {
        // 游客访问（permitAll）时 principal 为 null；游客浏览去重需要 IP 作为查看者 key
        return ApiResponse.ok(postService.getDetail(id,
                currentUser == null ? null : currentUser.userId(), IpUtils.getClientIp(request)));
    }

    // ===== 写路径 =====

    @Operation(summary = "创建帖子", description = "需登录；publish=true 直接发布并执行发布校验，否则保存草稿")
    @PostMapping
    public ResponseEntity<ApiResponse<PostDetailResponse>> create(@Valid @RequestBody PostCreateRequest request,
                                                                  @AuthenticationPrincipal AuthPrincipal currentUser) {
        PostDetailResponse detail = postService.create(currentUser.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(detail));
    }

    @Operation(summary = "更新帖子", description = "需登录且为作者；标签全量覆盖；已发布帖子保存时按发布校验，publish 仅用于草稿转发布")
    @PutMapping("/{id}")
    public ApiResponse<PostDetailResponse> update(@PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
                                                  @Valid @RequestBody PostUpdateRequest request,
                                                  @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(postService.update(id, currentUser.userId(), request));
    }

    @Operation(summary = "发布草稿", description = "仅作者；仅 DRAFT → PUBLISHED，重复发布返回 409/20005")
    @PostMapping("/{id}/publish")
    public ApiResponse<PostDetailResponse> publish(@PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
                                                   @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(postService.publish(id, currentUser.userId()));
    }

    @Operation(summary = "删除帖子", description = "需登录且为作者；逻辑删除；已发布帖子同步扣减用户/板块/标签计数")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
                                       @AuthenticationPrincipal AuthPrincipal currentUser) {
        postService.delete(id, currentUser.userId());
        return ResponseEntity.noContent().build();
    }
}
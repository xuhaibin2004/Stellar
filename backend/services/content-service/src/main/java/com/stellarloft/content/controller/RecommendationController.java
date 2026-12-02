package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.RecommendedPostResponse;
import com.stellarloft.content.vo.RelatedPostResponse;
import com.stellarloft.content.service.RecommendationService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 推荐接口（128–129）。
 *
 * <p>独立 Controller 而不是塞进 PostController：否则 content 模块会反向依赖 recommendation。
 * {@code /api/posts/{id}/related} 是 3 段路径，与既有 {@code GET /api/posts/{id}}（2 段）
 * 不冲突，Spring 会选择更具体的映射。
 */
@Tag(name = "推荐", description = "个性化推荐流与相关推荐")
@Validated
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class RecommendationController {

    private final RecommendationService recommendationService;

    @Operation(summary = "推荐帖子流（需登录）",
            description = "读时打分：时间衰减 + 互动 + 关注 / 兴趣标签 / 兴趣板块；分页在候选池内")
    @GetMapping("/recommendations/posts")
    public ApiResponse<PageResult<RecommendedPostResponse>> feed(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 20, message = "pageSize 最多 20") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(recommendationService.recommendedPosts(
                currentUser == null ? null : currentUser.userId(), page, pageSize));
    }

    @Operation(summary = "相关推荐（游客）",
            description = "同标签 / 同板块的内容相似推荐；源帖非 PUBLISHED 时 404；limit 1-10，默认 5")
    @GetMapping("/posts/{id}/related")
    public ApiResponse<List<RelatedPostResponse>> related(
            @PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
            @RequestParam(name = "limit", defaultValue = "5")
            @Min(value = 1, message = "limit 至少为 1")
            @Max(value = 10, message = "limit 最多 10") int limit,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(recommendationService.relatedPosts(
                id, limit, currentUser == null ? null : currentUser.userId()));
    }
}

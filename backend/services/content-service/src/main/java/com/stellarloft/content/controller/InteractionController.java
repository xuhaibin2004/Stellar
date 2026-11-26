package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.FavoriteToggleResponse;
import com.stellarloft.content.vo.InteractionStateResponse;
import com.stellarloft.content.vo.LikeToggleResponse;
import com.stellarloft.content.service.InteractionService;
import com.stellarloft.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 互动接口：点赞 / 收藏 / 互动状态 / 我的收藏。
 *
 * <p>路径分属 /api/posts/... 与 /api/users/me/favorites，因此类级只映射到 /api。
 * 点赞与收藏都是幂等的：重复点击返回成功且不重复计数。
 */
@Slf4j
@Tag(name = "互动", description = "点赞 / 收藏 / 我的收藏")
@Validated
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class InteractionController {

    private final InteractionService interactionService;

    @Operation(summary = "点赞", description = "需登录；幂等（已赞直接返回当前状态）；草稿帖 404")
    @PostMapping("/posts/{id}/like")
    public ApiResponse<LikeToggleResponse> like(@PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
                                                @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(interactionService.like(id, currentUser.userId()));
    }

    @Operation(summary = "取消点赞", description = "需登录；幂等（未赞也返回 liked=false 与当前计数）")
    @DeleteMapping("/posts/{id}/like")
    public ApiResponse<LikeToggleResponse> unlike(@PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
                                                  @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(interactionService.unlike(id, currentUser.userId()));
    }

    @Operation(summary = "收藏", description = "需登录；幂等；不影响作者获赞数")
    @PostMapping("/posts/{id}/favorite")
    public ApiResponse<FavoriteToggleResponse> favorite(@PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
                                                        @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(interactionService.favorite(id, currentUser.userId()));
    }

    @Operation(summary = "取消收藏", description = "需登录；幂等")
    @DeleteMapping("/posts/{id}/favorite")
    public ApiResponse<FavoriteToggleResponse> unfavorite(@PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
                                                          @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(interactionService.unfavorite(id, currentUser.userId()));
    }

    @Operation(summary = "帖子互动状态（游客）", description = "游客两个布尔恒 false；帖子不存在/草稿 → 404")
    @GetMapping("/posts/{id}/interactions")
    public ApiResponse<InteractionStateResponse> state(@PathVariable("id") @Positive(message = "帖子 ID 不合法") Long id,
                                                       @AuthenticationPrincipal AuthPrincipal currentUser) {
        // permitAll 路径：游客时 principal 为 null
        return ApiResponse.ok(interactionService.state(id, currentUser == null ? null : currentUser.userId()));
    }

    @Operation(summary = "我的收藏", description = "需登录；收藏时间倒序；只含仍公开可见的帖子")
    @GetMapping("/users/me/favorites")
    public ApiResponse<PageResult<PostListItemResponse>> myFavorites(
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(interactionService.pageMyFavorites(currentUser.userId(), page, pageSize));
    }
}
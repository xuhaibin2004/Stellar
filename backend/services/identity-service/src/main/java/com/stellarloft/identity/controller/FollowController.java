package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.security.AuthPrincipal;
import com.stellarloft.identity.vo.FollowResultResponse;
import com.stellarloft.identity.vo.FollowUserResponse;
import com.stellarloft.identity.service.FollowService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.identity.config.SecurityConfig;

/**
 * 关注接口（挂在 /api/users 下，与用户资源同前缀）。
 *
 * <p>粉丝 / 关注列表游客可读；关注与取消关注需登录（SecurityConfig 未放行，走 anyRequest）。
 */
@Tag(name = "关注", description = "关注 / 取消关注 / 粉丝列表 / 关注列表")
@Validated
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class FollowController {

    private final FollowService followService;

    @Operation(summary = "关注用户", description = "需登录；不能关注自己；最多关注 500 人；已关注幂等")
    @PostMapping("/{id}/follow")
    public ApiResponse<FollowResultResponse> follow(@PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
                                                    @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(followService.follow(currentUser.userId(), id));
    }

    @Operation(summary = "取消关注", description = "需登录；未关注也返回成功（幂等）")
    @DeleteMapping("/{id}/follow")
    public ApiResponse<FollowResultResponse> unfollow(@PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
                                                      @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(followService.unfollow(currentUser.userId(), id));
    }

    @Operation(summary = "粉丝列表（游客）", description = "按关注时间倒序；用户不存在返回 404")
    @GetMapping("/{id}/followers")
    public ApiResponse<PageResult<FollowUserResponse>> followers(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(followService.pageFollowers(id, page, pageSize,
                currentUser == null ? null : currentUser.userId()));
    }

    @Operation(summary = "关注列表（游客）", description = "按关注时间倒序；用户不存在返回 404")
    @GetMapping("/{id}/following")
    public ApiResponse<PageResult<FollowUserResponse>> following(
            @PathVariable("id") @Positive(message = "用户 ID 不合法") Long id,
            @RequestParam(name = "page", defaultValue = "1")
            @Min(value = 1, message = "page 至少为 1") int page,
            @RequestParam(name = "pageSize", defaultValue = "10")
            @Min(value = 1, message = "pageSize 至少为 1")
            @Max(value = 50, message = "pageSize 最多 50") int pageSize,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        return ApiResponse.ok(followService.pageFollowing(id, page, pageSize,
                currentUser == null ? null : currentUser.userId()));
    }
}

package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.security.AuthPrincipal;
import com.stellarloft.identity.vo.BadgeView;
import com.stellarloft.identity.service.BadgeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.stellarloft.identity.config.SecurityConfig;

/**
 * 徽章墙公开接口（游客可读；SecurityConfig 对 GET /api/badges 显式 permitAll）。
 * 不传 userId → 8 条定义全部 earned=false（游客的徽章图鉴）；传不存在的 userId → 404/20004。
 */
@Tag(name = "徽章", description = "徽章墙 / 徽章图鉴（公开读）")
@RestController
@RequestMapping("/api/badges")
@RequiredArgsConstructor
public class BadgeController {

    private final BadgeService badgeService;

    @Operation(summary = "徽章墙（游客）", description = "按 sort_order 升序；不传 userId 返回全部定义且 earned=false")
    @GetMapping
    public ApiResponse<List<BadgeView>> list(
            @RequestParam(name = "userId", required = false) Long userId,
            @AuthenticationPrincipal AuthPrincipal currentUser) {
        if (userId == null) {
            return ApiResponse.ok(badgeService.listDefinitions());
        }
        return ApiResponse.ok(badgeService.listWithOwnership(userId,
                currentUser == null ? null : currentUser.userId()));
    }
}

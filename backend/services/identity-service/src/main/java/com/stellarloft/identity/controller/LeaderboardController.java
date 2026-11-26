package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.identity.vo.LeaderboardResponse;
import com.stellarloft.identity.service.LeaderboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.stellarloft.identity.config.SecurityConfig;

/**
 * 排行榜公开接口（游客可读；SecurityConfig 对 GET /api/leaderboard 显式 permitAll）。
 * 总榜（不衰减、无周榜/月榜）、无缓存、不做分页，只取前 N（页面上写「总榜 · 前 N 名」）。
 */
@Tag(name = "排行榜", description = "声望 / 发帖 / 回答 / 采纳四类总榜（公开读）")
@Validated
@RestController
@RequestMapping("/api/leaderboard")
@RequiredArgsConstructor
public class LeaderboardController {

    private final LeaderboardService leaderboardService;

    @Operation(summary = "排行榜（游客）", description = "type=reputation（默认）/ posts / answers / accepted；limit 1-50 默认 20")
    @GetMapping
    public ApiResponse<LeaderboardResponse> top(
            @RequestParam(name = "type", defaultValue = "reputation") String type,
            @RequestParam(name = "limit", defaultValue = "20")
            @Min(value = 1, message = "limit 至少为 1")
            @Max(value = 50, message = "limit 最多 50") int limit) {
        return ApiResponse.ok(leaderboardService.top(type, limit));
    }
}

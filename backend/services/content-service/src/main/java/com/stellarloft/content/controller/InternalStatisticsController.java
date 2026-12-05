package com.stellarloft.content.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.stats.ContentStatsSnapshot;
import com.stellarloft.content.service.ContentStatisticsService;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * content 域统计内部接口（治理域运营看板专用，网关不暴露）。
 *
 * <p>垂直拆分后，治理域不再跨库直查 14 张 content 表，改为调用本端点拿到计数值。
 * 鉴权只有 {@code X-Internal-Token}（见 {@code InternalTokenFilter}），因此不进 Swagger（{@link Hidden}）。
 */
@Hidden
@Tag(name = "内部-统计", description = "运营看板聚合（X-Internal-Token）")
@RestController
@RequestMapping("/internal/statistics")
@RequiredArgsConstructor
public class InternalStatisticsController {

    private final ContentStatisticsService statisticsService;

    @Operation(summary = "content 域统计快照",
            description = "内容存量 / 待审 / 问答质量 / 互动全量与近 7 天；trendDays>0 时附七条按日趋势")
    @GetMapping("/content")
    public ApiResponse<ContentStatsSnapshot> content(
            @RequestParam("today") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate today,
            @RequestParam(name = "trendDays", defaultValue = "0") int trendDays) {
        return ApiResponse.ok(statisticsService.snapshot(today, trendDays));
    }
}

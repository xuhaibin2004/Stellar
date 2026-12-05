package com.stellarloft.identity.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.stats.IdentityStatsSnapshot;
import com.stellarloft.identity.service.IdentityStatisticsService;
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
 * identity 域统计内部接口（治理域运营看板专用，网关不暴露）。
 *
 * <p>垂直拆分后，治理域不再跨库直查 {@code t_user} / {@code t_account_token} /
 * {@code t_account_export}，改为调用本端点拿到计数值。鉴权只有 {@code X-Internal-Token}
 * （见 {@code InternalTokenFilter}），所以不进 Swagger（{@link Hidden}）。
 *
 * <p>{@code today} 必填、{@code trendDays} 可选：窗口口径由调用方决定，
 * 三个域的「近 7 天」才不会因为各机时钟 / 时区不同而互相错位一天。
 */
@Hidden
@Tag(name = "内部-统计", description = "运营看板聚合（X-Internal-Token）")
@RestController
@RequestMapping("/internal/statistics")
@RequiredArgsConstructor
public class InternalStatisticsController {

    private final IdentityStatisticsService statisticsService;

    @Operation(summary = "identity 域统计快照",
            description = "用户规模 / 生效处罚 / 两步验证 / 邮箱验证 / 注销与导出；trendDays>0 时附每日新增用户")
    @GetMapping("/identity")
    public ApiResponse<IdentityStatsSnapshot> identity(
            @RequestParam("today") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate today,
            @RequestParam(name = "trendDays", defaultValue = "0") int trendDays) {
        return ApiResponse.ok(statisticsService.snapshot(today, trendDays));
    }
}

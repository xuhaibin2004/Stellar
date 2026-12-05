package com.stellarloft.mail.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.common.api.stats.MailStatsSnapshot;
import com.stellarloft.mail.service.MailStatisticsService;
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
 * mail 域统计内部接口（治理域运营看板专用，网关不暴露）。
 *
 * <p>垂直拆分后，治理域不再跨库直查 {@code t_email_outbox} / {@code t_email_suppression}。
 * 鉴权只有 {@code X-Internal-Token}（见 {@code InternalTokenFilter}），因此不进 Swagger（{@link Hidden}）。
 *
 * <p>与 {@link InternalMailController}（{@code /internal/mails}，投递命令面）分开挂载：
 * 统计是纯读、无副作用，混进命令面会让「谁有权限读看板」和「谁能发信」两件事糊在一起。
 */
@Hidden
@Tag(name = "内部-统计", description = "运营看板聚合（X-Internal-Token）")
@RestController
@RequestMapping("/internal/statistics")
@RequiredArgsConstructor
public class InternalStatisticsController {

    private final MailStatisticsService statisticsService;

    @Operation(summary = "mail 域统计快照",
            description = "五态分布 / 类别分布 / 近 7 天发送结果 / 硬退信 / 抑制数 / 平均尝试次数；"
                    + "trendDays>0 时附每日发信数")
    @GetMapping("/mail")
    public ApiResponse<MailStatsSnapshot> mail(
            @RequestParam("today") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate today,
            @RequestParam(name = "trendDays", defaultValue = "0") int trendDays) {
        return ApiResponse.ok(statisticsService.snapshot(today, trendDays));
    }
}

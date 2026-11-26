package com.stellarloft.governance.controller;

import com.stellarloft.common.api.ApiResponse;
import com.stellarloft.governance.vo.AccountStatsResponse;
import com.stellarloft.governance.vo.DailyMetricResponse;
import com.stellarloft.governance.vo.EngagementStatsResponse;
import com.stellarloft.governance.vo.MailStatsResponse;
import com.stellarloft.governance.vo.ModerationStatsResponse;
import com.stellarloft.governance.vo.OverviewResponse;
import com.stellarloft.governance.vo.QaStatsResponse;
import com.stellarloft.governance.service.StatisticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 数据统计（仅 ADMIN：站点级运营数据；只读，不返回 email / phone 等隐私字段）。
 * URL 规则（/api/admin/**）之外，方法级再收紧到 ADMIN。
 */
@Tag(name = "审核-数据统计", description = "总量卡片 / 按日趋势 / 问答质量 / 治理数据 / 邮件投递 / 账号生命周期 / 互动（仅 ADMIN）")
@Validated
@RestController
@RequestMapping("/api/admin/statistics")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminStatisticsController {

    private final StatisticsService statisticsService;

    @Operation(summary = "总量卡片", description = "用户/帖子/问题/回答/评论 + 待审、待处理举报、生效处罚")
    @GetMapping("/overview")
    public ApiResponse<OverviewResponse> overview() {
        return ApiResponse.ok(statisticsService.overview());
    }

    @Operation(summary = "按日趋势", description = "days 1-90（默认 30）；缺失日期补 0，日期连续")
    @GetMapping("/trend")
    public ApiResponse<List<DailyMetricResponse>> trend(
            @RequestParam(name = "days", defaultValue = "30")
            @Min(value = 1, message = "days 至少为 1")
            @Max(value = 90, message = "days 最多 90") int days) {
        return ApiResponse.ok(statisticsService.trend(days));
    }

    @Operation(summary = "问答质量", description = "回答率 / 解决率 / 平均每问回答数 / 平均首答分钟")
    @GetMapping("/qa")
    public ApiResponse<QaStatsResponse> qa() {
        return ApiResponse.ok(statisticsService.qa());
    }

    @Operation(summary = "治理数据", description = "举报状态分布 / 近 7 天治理动作数 / 生效处罚数")
    @GetMapping("/moderation")
    public ApiResponse<ModerationStatsResponse> moderation() {
        return ApiResponse.ok(statisticsService.moderation());
    }

    @Operation(summary = "邮件投递快照",
            description = "五态分布 / 发信结构七类 / 硬退信 / 抑制数 / 平均尝试次数；"
                    + "近 7 天按 created_at 入队时间，成功率 = sent / (sent + failed)，skipped 不拉低（分母 0 为 null）")
    @GetMapping("/mail")
    public ApiResponse<MailStatsResponse> mail() {
        return ApiResponse.ok(statisticsService.mailStats());
    }

    @Operation(summary = "账号生命周期快照",
            description = "用户双态 / 待确认注销 / 导出四态 / 2FA 启用数 / 邮箱验证数与验证率（usersTotal = 0 时为 null）")
    @GetMapping("/account")
    public ApiResponse<AccountStatsResponse> account() {
        return ApiResponse.ok(statisticsService.accountStats());
    }

    @Operation(summary = "互动快照",
            description = "四类投票 / 点赞 / 收藏的全量计数与近 7 天计数（近 7 天按 created_at 发生时间）")
    @GetMapping("/engagement")
    public ApiResponse<EngagementStatsResponse> engagement() {
        return ApiResponse.ok(statisticsService.engagementStats());
    }
}
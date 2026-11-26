package com.stellarloft.governance.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 单日趋势指标（日期连续，缺失补 0；数字一律 JSON number）。
 */
@Schema(description = "单日趋势指标")
public record DailyMetricResponse(

        @Schema(description = "日期（yyyy-MM-dd）")
        String date,

        @Schema(description = "新增用户")
        int newUsers,

        @Schema(description = "发帖量（按审核通过时间计）")
        int posts,

        @Schema(description = "提问量（PUBLISHED，按创建时间计）")
        int questions,

        @Schema(description = "回答量（PUBLISHED，按创建时间计）")
        int answers,

        @Schema(description = "评论量")
        int comments,

        @Schema(description = "去重浏览者（登录按 ID、游客按 IP 哈希；未浏览的用户不计）")
        int visitors,

        @Schema(description = "登录活跃用户（当日有浏览记录的登录用户去重）")
        int activeUsers,

        @Schema(description = "四类投票合计（第二十五轮新增；互动行发生日口径）")
        int votes,

        @Schema(description = "发信量（第二十五轮新增；按 sent_at 终态日计）")
        int emailsSent
) {
}

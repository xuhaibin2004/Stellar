package com.stellarloft.governance.client;

import com.stellarloft.common.api.stats.ContentStatsSnapshot;
import com.stellarloft.common.api.stats.IdentityStatsSnapshot;
import com.stellarloft.common.api.stats.MailStatsSnapshot;

import java.time.LocalDate;

/**
 * 三域统计快照门面（governance 侧唯一的跨域统计入口）。
 *
 * <p>垂直拆分后，运营看板不再直查别人的库：identity / content / mail 各自在自己的库里聚合，
 * 治理域只负责「取回来 + 组装对外契约」。这层门面存在的意义是让
 * {@code StatisticsServiceImpl} 不直接依赖三个 Feign 接口——单测里换成一个桩就能覆盖
 * 全部补零 / 比率 / 空值语义。
 *
 * <p>失败策略：<b>fail-closed</b>。看板上的 0 和「真的没数据」长得一模一样，
 * 静默降级会直接误导运营判断；宁可让管理员看到一次错误重试。
 */
public interface StatisticsSnapshotFacade {

    /**
     * @param today     业务日期（调用方时区下的「今天」），三域共用，保证「近 7 天」窗口不错位
     * @param trendDays 趋势天数；{@code 0} = 不需要趋势（不查库）
     */
    IdentityStatsSnapshot identity(LocalDate today, int trendDays);

    /** @see #identity(LocalDate, int) */
    ContentStatsSnapshot content(LocalDate today, int trendDays);

    /** @see #identity(LocalDate, int) */
    MailStatsSnapshot mail(LocalDate today, int trendDays);
}

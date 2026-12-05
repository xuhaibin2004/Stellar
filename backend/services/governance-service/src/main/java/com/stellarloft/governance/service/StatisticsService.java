package com.stellarloft.governance.service;

import com.stellarloft.governance.vo.AccountStatsResponse;
import com.stellarloft.governance.vo.DailyMetricResponse;
import com.stellarloft.governance.vo.EngagementStatsResponse;
import com.stellarloft.governance.vo.MailStatsResponse;
import com.stellarloft.governance.vo.ModerationStatsResponse;
import com.stellarloft.governance.vo.OverviewResponse;
import com.stellarloft.governance.vo.QaStatsResponse;

import java.util.List;

/**
 * 数据统计服务（仅 ADMIN，只读）。
 *
 * <p>依赖方向：statistics 不依赖任何业务模块的 Service，只依赖
 * {@code StatisticsSnapshotFacade}（跨域统计的内部 RPC 门面）与本域 {@code StatisticsMapper}。
 * 垂直拆分后不再有「只读跨表聚合」例外——外部域的数据一律由数据所有者自己聚合。
 */
public interface StatisticsService {

    /** 总量卡片 */
    OverviewResponse overview();

    /** 按日趋势（days 1-90，默认 30；缺失日期补 0，返回连续日期） */
    List<DailyMetricResponse> trend(int days);

    /** 问答质量（回答率 / 解决率 / 平均首答分钟） */
    QaStatsResponse qa();

    /** 治理数据（举报分布 / 近 7 天动作数 / 生效处罚数） */
    ModerationStatsResponse moderation();

    /** 邮件投递快照（仅 ADMIN，只读，无 PII；近 7 天按 created_at 入队时间） */
    MailStatsResponse mailStats();

    /** 账号生命周期快照（仅 ADMIN，只读，无 PII；注销 / 导出 / 2FA / 邮箱验证） */
    AccountStatsResponse accountStats();

    /** 互动快照（仅 ADMIN，只读，无 PII；四类投票 + 点赞收藏全量与近 7 天） */
    EngagementStatsResponse engagementStats();
}

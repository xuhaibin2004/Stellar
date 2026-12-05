package com.stellarloft.governance.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 治理域统计 Mapper（仅 ADMIN 的只读聚合）。
 *
 * <p><b>垂直拆分后的边界</b>：本 Mapper 只允许出现治理域自己的表 ——
 * {@code t_report} / {@code t_moderation_log} / {@code t_announcement} / {@code t_announcement_read} /
 * {@code t_sensitive_word} / {@code t_appeal}。用户数、内容数、邮件投递这些维度已经下沉到
 * 数据所有者服务（{@code GET /internal/statistics/{identity|content|mail}}），
 * 由 {@code StatisticsServiceImpl} 通过 {@code StatisticsSnapshotFacade} 取回后组装。
 *
 * <p>历史包袱已清除：本接口曾经直查 19 张外部域表（用户 / 帖子 / 问题 / 回答 / 三类评论 /
 * 两张浏览日表 / 四类投票 / 点赞 / 收藏 / 邮件 outbox / 投递抑制 / 账号令牌 / 账号导出），
 * 同库共连时靠「只读 + 只写 @Select」自我约束；拆库后这条路已经物理上走不通。
 *
 * <p>约束：只允许 SELECT；显式带状态口径；不得出现 INSERT / UPDATE / DELETE；
 * 不返回 email / phone 等隐私字段。
 */
@Mapper
public interface StatisticsMapper {

    /** 待处理举报数（总量卡片用；举报状态字面量见 {@code ReportStatus}） */
    @Select("SELECT COUNT(*) FROM t_report WHERE status = 'PENDING'")
    long pendingReportCount();

    /** 举报状态分布原始行（补零由 Service 层按状态常量负责） */
    @Select("SELECT status, COUNT(*) AS c FROM t_report GROUP BY status")
    List<Map<String, Object>> reportDistribution();

    /** 治理动作数（近 7 天窗口由调用方给出，Mapper 不碰时钟） */
    @Select("SELECT COUNT(*) FROM t_moderation_log WHERE created_at >= #{from}")
    long actionsSince(@Param("from") LocalDate from);
}

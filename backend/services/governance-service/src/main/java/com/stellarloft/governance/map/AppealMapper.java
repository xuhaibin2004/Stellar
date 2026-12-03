package com.stellarloft.governance.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.governance.entity.Appeal;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 申诉工单 Mapper（仅 governance 域内部使用）。
 *
 * <p>全部状态流转走「条件更新 + 检查影响行数」的 CAS 语义：并发只有一个赢家，
 * 0 行即失败（绝不先 select 再 update）。
 *
 * <p>SQL 同时兼容 MySQL 8.0 与 H2 2.3.x {@code MODE=MySQL}：
 * <ul>
 *   <li>不使用 {@code UPDATE ... LIMIT}（MySQL 方言，H2 不支持）；</li>
 *   <li>不使用 {@code FOR UPDATE SKIP LOCKED}（H2 支持不完整）；</li>
 *   <li>{@code ORDER BY ... LIMIT n} 只在纯 SELECT 中出现；</li>
 *   <li>{@code FOR UPDATE} 只出现在纯 SELECT 中（与 {@code ReportMapper#lockPendingByTarget} 同口径）。</li>
 * </ul>
 */
public interface AppealMapper extends BaseMapper<Appeal> {

    /**
     * 审批抢占：PENDING → PROCESSING。返回 1 表示本请求是赢家，0 表示已被他人接管或已处理。
     *
     * <p>必须在独立短事务内调用，调用后立刻提交，远端联动期间不持有任何行锁。
     */
    @Update("UPDATE t_appeal SET status = 'PROCESSING', handled_by = #{operatorId}, "
            + "updated_at = #{now} WHERE id = #{id} AND status = 'PENDING'")
    int claimForProcessing(@Param("id") Long id,
                           @Param("operatorId") Long operatorId,
                           @Param("now") LocalDateTime now);

    /**
     * 通过终态：PROCESSING → APPROVED。同时清空 pending_guard 释放 {@code uk_appeal_active_guard}，
     * 使同一目标日后可再次申诉（仍受 30 天次数上限约束）。
     */
    @Update("UPDATE t_appeal SET status = 'APPROVED', handled_by = #{operatorId}, handled_at = #{now}, "
            + "handle_note = #{note}, restoration_status = #{restorationStatus}, "
            + "pending_guard = NULL, updated_at = #{now} "
            + "WHERE id = #{id} AND status = 'PROCESSING'")
    int markApproved(@Param("id") Long id,
                     @Param("operatorId") Long operatorId,
                     @Param("note") String note,
                     @Param("restorationStatus") String restorationStatus,
                     @Param("now") LocalDateTime now);

    /**
     * 驳回终态：PENDING → REJECTED（单步 CAS，不引入 PROCESSING 中间态）。
     *
     * <p>restoration_status 固定写 {@code 'NONE'}——驳回不触发任何联动恢复。
     */
    @Update("UPDATE t_appeal SET status = 'REJECTED', handled_by = #{operatorId}, handled_at = #{now}, "
            + "handle_note = #{note}, restoration_status = 'NONE', "
            + "pending_guard = NULL, updated_at = #{now} "
            + "WHERE id = #{id} AND status = 'PENDING'")
    int markRejected(@Param("id") Long id,
                     @Param("operatorId") Long operatorId,
                     @Param("note") String note,
                     @Param("now") LocalDateTime now);

    /**
     * 用户撤回：仅本人且仅 PENDING → WITHDRAWN。
     *
     * <p>pending_guard 置 NULL 释放唯一键（撤回后立刻可重新提交，但仍计入频控与 30 天次数）。
     */
    @Update("UPDATE t_appeal SET status = 'WITHDRAWN', pending_guard = NULL, "
            + "handle_note = #{note}, updated_at = #{now} "
            + "WHERE id = #{id} AND applicant_id = #{applicantId} AND status = 'PENDING'")
    int withdraw(@Param("id") Long id,
                 @Param("applicantId") Long applicantId,
                 @Param("note") String note,
                 @Param("now") LocalDateTime now);

    /**
     * 远端联动失败回退：PROCESSING → PENDING。
     *
     * <p>pending_guard 保持 1（仍在途，继续占唯一键），handled_by 清空，让管理员可重试。
     */
    @Update("UPDATE t_appeal SET status = 'PENDING', handled_by = NULL, updated_at = #{now} "
            + "WHERE id = #{id} AND status = 'PROCESSING'")
    int rollbackToPending(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * 僵尸回收：超过 {@code staleBefore} 仍停留在 PROCESSING 的工单批量退回 PENDING。
     *
     * <p><b>不写 LIMIT</b>：{@code UPDATE ... LIMIT} 是 MySQL 方言，H2 {@code MODE=MySQL} 不支持；
     * 僵尸行数量天然极少（只有「进程在远端调用中途崩溃」才会产生），全量更新无性能风险。
     */
    @Update("UPDATE t_appeal SET status = 'PENDING', handled_by = NULL, updated_at = #{now} "
            + "WHERE status = 'PROCESSING' AND updated_at < #{staleBefore}")
    int releaseStaleProcessing(@Param("staleBefore") LocalDateTime staleBefore,
                               @Param("now") LocalDateTime now);

    /**
     * 30 天窗口内同一用户对同一目标的「已进入终态」申诉次数（频次上限校验）。
     *
     * <p>只统计 APPROVED / REJECTED：WITHDRAWN 不计入（用户主动放弃不算用掉次数）。
     */
    @Select("SELECT COUNT(*) FROM t_appeal WHERE applicant_id = #{applicantId} "
            + "AND appeal_type = #{appealType} AND target_type = #{targetType} "
            + "AND target_id = #{targetId} AND status IN ('APPROVED', 'REJECTED') "
            + "AND created_at >= #{since}")
    int countRecentByTarget(@Param("applicantId") Long applicantId,
                            @Param("appealType") String appealType,
                            @Param("targetType") String targetType,
                            @Param("targetId") Long targetId,
                            @Param("since") LocalDateTime since);

    /**
     * 注销收敛：该用户全部在途申诉 → WITHDRAWN（幂等，重复调用返回 0）。
     *
     * <p>保留历史终态行（申诉是治理凭证，不删）。
     */
    @Update("UPDATE t_appeal SET status = 'WITHDRAWN', pending_guard = NULL, "
            + "handle_note = #{note}, updated_at = #{now} "
            + "WHERE applicant_id = #{userId} AND status IN ('PENDING', 'PROCESSING')")
    int purgePendingByUser(@Param("userId") Long userId,
                           @Param("note") String note,
                           @Param("now") LocalDateTime now);
}

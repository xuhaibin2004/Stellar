package com.stellarloft.identity.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * identity 域统计 Mapper（治理域运营看板专用的只读聚合，{@code GET /internal/statistics/identity}）。
 *
 * <p>垂直拆分后统计不再由治理域跨库直查：治理域调本域内部接口，本域在自己的库里聚合。
 * 因此这里可以放心写 {@code @Select}，涉及的表全部在 identity 域白名单内
 * （{@code t_user} / {@code t_account_token} / {@code t_account_export}）。
 *
 * <p>约束：只允许 SELECT；显式带 {@code deleted} 口径；<b>不返回 email / phone / password_hash</b>
 * 等 PII——看板只需要计数。
 */
@Mapper
public interface IdentityStatisticsMapper {

    /**
     * 用户规模与生效处罚（一条标量子查询，六个计数）。
     *
     * <p>{@code banned} 口径：{@code status = 'BANNED'} 且 {@code banned_until} 为 NULL（永久）
     * 或尚未到期。已到期但定时任务还没回写 {@code status} 的行不计入——看板要的是
     * 「此刻真正被限制的人」，不是「状态字段里写着 BANNED 的人」。
     */
    @Select("""
            SELECT
              (SELECT COUNT(*) FROM t_user WHERE deleted = 0)                                   AS users_total,
              (SELECT COUNT(*) FROM t_user WHERE deleted = 1)                                   AS users_deleted,
              (SELECT COUNT(*) FROM t_user WHERE deleted = 0 AND status = 'BANNED'
                 AND (banned_until IS NULL OR banned_until > NOW()))                            AS banned_users,
              (SELECT COUNT(*) FROM t_user WHERE deleted = 0 AND muted_until > NOW())           AS muted_users,
              (SELECT COUNT(*) FROM t_user WHERE deleted = 0 AND totp_enabled_at IS NOT NULL)   AS two_factor_enabled,
              (SELECT COUNT(*) FROM t_user WHERE deleted = 0 AND email_verified_at IS NOT NULL) AS email_verified
            """)
    Map<String, Object> userCounters();

    /** 每日新增用户（{@code created_at} 口径；已注销用户不计入发帖量口径的历史统计保持一致） */
    @Select("""
            SELECT DATE(created_at) AS d, COUNT(*) AS c FROM t_user
            WHERE deleted = 0 AND created_at >= #{from} GROUP BY DATE(created_at)
            """)
    List<Map<String, Object>> trendNewUsers(@Param("from") LocalDate from);

    /**
     * 待确认注销数：{@code purpose = 'DELETE_ACCOUNT'} 字面量与
     * {@code AccountTokenPurpose.DELETE_ACCOUNT.name()} 逐字一致（SQL 无法引用 Java 常量）；
     * 未消费（{@code used_at IS NULL}）且未过期才算「待确认」。
     */
    @Select("""
            SELECT COUNT(*) FROM t_account_token
            WHERE purpose = 'DELETE_ACCOUNT' AND used_at IS NULL AND expires_at > NOW()
            """)
    long pendingDeletionCount();

    /** 导出状态分布原始行（补零由调用方按 {@code ExportStatus} 常量负责） */
    @Select("SELECT status, COUNT(*) AS c FROM t_account_export GROUP BY status")
    List<Map<String, Object>> exportStatusCounts();

    /** 近 7 天发起的导出数 */
    @Select("SELECT COUNT(*) FROM t_account_export WHERE created_at >= #{from}")
    long exportWindow7d(@Param("from") LocalDate from);
}

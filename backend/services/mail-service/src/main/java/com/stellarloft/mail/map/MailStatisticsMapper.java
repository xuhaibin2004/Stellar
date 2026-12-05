package com.stellarloft.mail.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * mail 域统计 Mapper（治理域运营看板专用的只读聚合，{@code GET /internal/statistics/mail}）。
 *
 * <p>垂直拆分后统计不再由治理域跨库直查：涉及的表全部在 mail 域白名单内
 * （{@code t_email_outbox} / {@code t_email_suppression}），所以这里可以放心写 {@code @Select}。
 *
 * <p>约束：只允许 SELECT；<b>不出 {@code to_email}</b>（收件地址属 PII），只下发计数。
 * 状态 / 类别字面量与 {@code MailStatus} / {@code MailCategory} 逐字一致（SQL 无法引用 Java 常量，
 * 故在测试里做字符串一致性断言）。
 */
@Mapper
public interface MailStatisticsMapper {

    /** outbox 五态分布原始行（补零由调用方按 {@code MailStatusRef} 常量负责） */
    @Select("SELECT status, COUNT(*) AS c FROM t_email_outbox GROUP BY status")
    List<Map<String, Object>> outboxStatusCounts();

    /**
     * 近 7 天窗口（{@code created_at} 入队口径）：条件聚合一条出 SENT / FAILED / SKIPPED 三数。
     *
     * <p>用 {@code COUNT(CASE WHEN ... THEN 1 END)} 而不是 {@code COUNT(IF(...))}：
     * 前者 MySQL / H2 同语义，不会让测试库和生产库跑出两种结果。
     */
    @Select("""
            SELECT COUNT(CASE WHEN status = 'SENT' THEN 1 END)    AS sent,
                   COUNT(CASE WHEN status = 'FAILED' THEN 1 END)  AS failed,
                   COUNT(CASE WHEN status = 'SKIPPED' THEN 1 END) AS skipped
            FROM t_email_outbox WHERE created_at >= #{from}
            """)
    Map<String, Object> outboxWindow(@Param("from") LocalDate from);

    /** 硬退信数（{@code failure_class = 'PERMANENT'}，字面量与 {@code MailBounceClassifier.PERMANENT} 一致） */
    @Select("SELECT COUNT(*) FROM t_email_outbox WHERE failure_class = 'PERMANENT'")
    long hardBounceCount();

    /** 抑制列表行数（物理行，无 deleted 列） */
    @Select("SELECT COUNT(*) FROM t_email_suppression")
    long suppressionCount();

    /** SENT 行平均尝试次数（一位小数；无 SENT 行返回 NULL） */
    @Select("SELECT ROUND(AVG(attempts), 1) FROM t_email_outbox WHERE status = 'SENT'")
    Double avgAttemptsSent();

    /** 发信结构原始行（补零由调用方按 {@code MailCategoryRef} 七枚举负责；parse-null 脏值不计入） */
    @Select("SELECT category, COUNT(*) AS c FROM t_email_outbox GROUP BY category")
    List<Map<String, Object>> outboxCategoryCounts();

    /** 发信按日（SENT 终态行按 {@code sent_at} 计；status 字面量与 {@code MailStatus.SENT} 一致） */
    @Select("""
            SELECT DATE(sent_at) AS d, COUNT(*) AS c FROM t_email_outbox
            WHERE status = 'SENT' AND sent_at >= #{from} GROUP BY DATE(sent_at)
            """)
    List<Map<String, Object>> trendEmailsSent(@Param("from") LocalDate from);
}

package com.stellarloft.governance.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import com.stellarloft.identity.api.ExportStatus;

/**
 * 统计 Mapper（仅 ADMIN 的只读聚合）。
 *
 * <p><b>模块边界例外（必须写进 backend/README）</b>：本模块只读、跨表聚合，
 * 不注入任何业务 Service，只在统计 Mapper 里写 @Select。理由是「按日聚合 + 跨 identity /
 * content / mail 多域表 + 去重并集」无法用 Service 拼装，硬拆会给每个模块塞进只为报表存在的查询方法。
 * 跨域表清单与只读约束见 backend/README「过渡期共库与只读跨域 Mapper 白名单」。
 * 约束：只允许 SELECT；显式带 deleted = 0；内容表显式带 status = 'PUBLISHED'；
 * 不得出现 INSERT / UPDATE / DELETE；不返回 email / phone 等隐私字段。
 */
@Mapper
public interface StatisticsMapper {

    /** 总量卡片：一条 SQL 的标量子查询（全为只读 COUNT） */
    @Select("""
            SELECT
              (SELECT COUNT(*) FROM t_user       WHERE deleted = 0)                          AS users,
              (SELECT COUNT(*) FROM t_post       WHERE deleted = 0 AND status = 'PUBLISHED')  AS posts,
              (SELECT COUNT(*) FROM t_question   WHERE deleted = 0 AND status = 'PUBLISHED')  AS questions,
              (SELECT COUNT(*) FROM t_answer     WHERE deleted = 0 AND status = 'PUBLISHED')  AS answers,
              (SELECT
                 (SELECT COUNT(*) FROM t_comment c
                    JOIN t_post p ON p.id = c.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
                   WHERE c.deleted = 0)
               + (SELECT COUNT(*) FROM t_answer_comment ac
                    JOIN t_answer a ON a.id = ac.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                    JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
                   WHERE ac.deleted = 0)
               + (SELECT COUNT(*) FROM t_question_comment qc
                    JOIN t_question q ON q.id = qc.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
                   WHERE qc.deleted = 0))                                                    AS comments,
              (SELECT COUNT(*) FROM t_report     WHERE status = 'PENDING')                    AS pendingReports,
              (SELECT COUNT(*) FROM t_post       WHERE deleted = 0 AND status = 'PENDING')
            + (SELECT COUNT(*) FROM t_question   WHERE deleted = 0 AND status = 'PENDING')
            + (SELECT COUNT(*) FROM t_answer      WHERE deleted = 0 AND status = 'PENDING')   AS pendingReviews,
              (SELECT COUNT(*) FROM t_user       WHERE deleted = 0 AND status = 'BANNED'
                 AND (banned_until IS NULL OR banned_until > NOW()))                          AS bannedUsers,
              (SELECT COUNT(*) FROM t_user       WHERE deleted = 0 AND muted_until > NOW())   AS mutedUsers
            """)
    Map<String, Object> overview();

    // ===== 趋势（按日聚合；Java 侧合并成连续日期并补 0） =====

    @Select("""
            SELECT DATE(created_at) AS d, COUNT(*) AS c FROM t_user
            WHERE deleted = 0 AND created_at >= #{from} GROUP BY DATE(created_at)
            """)
    List<Map<String, Object>> trendNewUsers(@Param("from") LocalDate from);

    /** 帖子按 published_at 计（审核通过口径：待审/未通过不计入发帖量） */
    @Select("""
            SELECT DATE(published_at) AS d, COUNT(*) AS c FROM t_post
            WHERE deleted = 0 AND status = 'PUBLISHED' AND published_at >= #{from}
            GROUP BY DATE(published_at)
            """)
    List<Map<String, Object>> trendPosts(@Param("from") LocalDate from);

    @Select("""
            SELECT DATE(created_at) AS d, COUNT(*) AS c FROM t_question
            WHERE deleted = 0 AND status = 'PUBLISHED' AND created_at >= #{from}
            GROUP BY DATE(created_at)
            """)
    List<Map<String, Object>> trendQuestions(@Param("from") LocalDate from);

    @Select("""
            SELECT DATE(created_at) AS d, COUNT(*) AS c FROM t_answer
            WHERE deleted = 0 AND status = 'PUBLISHED' AND created_at >= #{from}
            GROUP BY DATE(created_at)
            """)
    List<Map<String, Object>> trendAnswers(@Param("from") LocalDate from);

    @Select("""
            SELECT d, COUNT(*) AS c FROM (
                SELECT DATE(c.created_at) AS d FROM t_comment c
                  JOIN t_post p ON p.id = c.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
                 WHERE c.deleted = 0 AND c.created_at >= #{from}
                UNION ALL
                SELECT DATE(ac.created_at) AS d FROM t_answer_comment ac
                  JOIN t_answer a ON a.id = ac.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                  JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
                 WHERE ac.deleted = 0 AND ac.created_at >= #{from}
                UNION ALL
                SELECT DATE(qc.created_at) AS d FROM t_question_comment qc
                  JOIN t_question q ON q.id = qc.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
                 WHERE qc.deleted = 0 AND qc.created_at >= #{from}
            ) x GROUP BY d
            """)
    List<Map<String, Object>> trendComments(@Param("from") LocalDate from);

    /** 浏览者（含游客）：两表 UNION 先去重再按日 COUNT DISTINCT viewer_key */
    @Select("""
            SELECT d, COUNT(DISTINCT viewer_key) AS c FROM (
                SELECT view_date AS d, viewer_key FROM t_post_view_daily     WHERE view_date >= #{from}
                UNION
                SELECT view_date AS d, viewer_key FROM t_question_view_daily WHERE view_date >= #{from}
            ) x GROUP BY d
            """)
    List<Map<String, Object>> trendVisitors(@Param("from") LocalDate from);

    /** 登录活跃用户：同一并集加 u: 前缀过滤（游客按 IP 哈希不计） */
    @Select("""
            SELECT d, COUNT(DISTINCT viewer_key) AS c FROM (
                SELECT view_date AS d, viewer_key FROM t_post_view_daily     WHERE view_date >= #{from}
                UNION
                SELECT view_date AS d, viewer_key FROM t_question_view_daily WHERE view_date >= #{from}
            ) x WHERE viewer_key LIKE 'u:%' GROUP BY d
            """)
    List<Map<String, Object>> trendActiveUsers(@Param("from") LocalDate from);

    // ===== 问答质量 =====

    @Select("""
            SELECT COUNT(*)                                                        AS total,
                   COALESCE(SUM(answer_count > 0), 0)                              AS answered,
                   COALESCE(SUM(accepted_answer_id IS NOT NULL), 0)                AS solved,
                   COALESCE(SUM(answer_count), 0)                                  AS answerTotal
            FROM t_question WHERE deleted = 0 AND status = 'PUBLISHED'
            """)
    Map<String, Object> qaSummary();

    /** 平均首答时长（分钟；无已回答问题返回 NULL） */
    @Select("""
            SELECT ROUND(AVG(TIMESTAMPDIFF(MINUTE, q.created_at, a.first_at)))
            FROM t_question q
            JOIN (SELECT question_id, MIN(created_at) AS first_at FROM t_answer
                  WHERE deleted = 0 AND status = 'PUBLISHED' GROUP BY question_id) a ON a.question_id = q.id
            WHERE q.deleted = 0 AND q.status = 'PUBLISHED'
            """)
    Integer avgFirstAnswerMinutes();

    // ===== 治理 =====

    @Select("SELECT status, COUNT(*) AS c FROM t_report GROUP BY status")
    List<Map<String, Object>> reportDistribution();

    @Select("SELECT COUNT(*) FROM t_moderation_log WHERE created_at >= #{from}")
    long actionsSince(@Param("from") LocalDate from);

    @Select("""
            SELECT COUNT(*) FROM t_user WHERE deleted = 0 AND status = 'BANNED'
              AND (banned_until IS NULL OR banned_until > NOW())
            """)
    long activeBans();

    @Select("SELECT COUNT(*) FROM t_user WHERE deleted = 0 AND muted_until > NOW()")
    long activeMutes();

    // ===== 邮件投递（第二十五轮；只读聚合，状态 / 类别字面量与 MailStatus / MailCategory 逐字一致） =====

    /** outbox 五态分布原始行（Java 侧按 MailStatus 常量补零） */
    @Select("SELECT status, COUNT(*) AS c FROM t_email_outbox GROUP BY status")
    List<Map<String, Object>> outboxStatusCounts();

    /** 近 7 天窗口（created_at 入队口径，取舍 317）：条件聚合一条出 SENT / FAILED / SKIPPED 三数 */
    @Select("""
            SELECT COUNT(CASE WHEN status = 'SENT' THEN 1 END)     AS sent,
                   COUNT(CASE WHEN status = 'FAILED' THEN 1 END)   AS failed,
                   COUNT(CASE WHEN status = 'SKIPPED' THEN 1 END)  AS skipped
            FROM t_email_outbox WHERE created_at >= #{from}
            """)
    Map<String, Object> outboxWindow7d(@Param("from") LocalDate from);

    /** 硬退信数（failure_class = 'PERMANENT'，字面量与 MailBounceClassifier.PERMANENT 逐字一致） */
    @Select("SELECT COUNT(*) FROM t_email_outbox WHERE failure_class = 'PERMANENT'")
    long hardBounceCount();

    /** 抑制列表行数 */
    @Select("SELECT COUNT(*) FROM t_email_suppression")
    long suppressionCount();

    /** SENT 行平均尝试次数（一位小数；无 SENT 行返回 NULL，镜像 avgFirstAnswerMinutes） */
    @Select("SELECT ROUND(AVG(attempts), 1) FROM t_email_outbox WHERE status = 'SENT'")
    Double avgAttemptsSent();

    /** 发信结构原始行（Java 侧按 MailCategory 七枚举补零；parse-null 脏值不计入） */
    @Select("SELECT category, COUNT(*) AS c FROM t_email_outbox GROUP BY category")
    List<Map<String, Object>> outboxCategoryCounts();

    // ===== 账号生命周期（第二十五轮；注销 / 导出域只读聚合） =====

    /** 用户双态 + 2FA + 邮箱验证（标量子查询一条；均带 deleted 口径） */
    @Select("""
            SELECT
              (SELECT COUNT(*) FROM t_user WHERE deleted = 0)                              AS usersTotal,
              (SELECT COUNT(*) FROM t_user WHERE deleted = 1)                              AS usersDeleted,
              (SELECT COUNT(*) FROM t_user WHERE deleted = 0 AND totp_enabled_at IS NOT NULL)    AS twoFactorEnabled,
              (SELECT COUNT(*) FROM t_user WHERE deleted = 0 AND email_verified_at IS NOT NULL)  AS emailVerified
            """)
    Map<String, Object> userLifecycleCounts();

    /**
     * 待确认注销数：purpose = 'DELETE_ACCOUNT' 字面量与 {@code AccountTokenPurpose.DELETE_ACCOUNT.name()}
     * 逐字一致（SQL 无法引用 Java 常量）；未消费（used_at IS NULL）且未过期。
     */
    @Select("""
            SELECT COUNT(*) FROM t_account_token
            WHERE purpose = 'DELETE_ACCOUNT' AND used_at IS NULL AND expires_at > NOW()
            """)
    long pendingDeletionCount();

    /** 导出四态分布原始行（Java 侧按 ExportStatus 常量补零） */
    @Select("SELECT status, COUNT(*) AS c FROM t_account_export GROUP BY status")
    List<Map<String, Object>> exportStatusCounts();

    /** 近 7 天发起的导出数 */
    @Select("SELECT COUNT(*) FROM t_account_export WHERE created_at >= #{from}")
    long exportWindow7d(@Param("from") LocalDate from);

    // ===== 互动（第二十五轮；四类投票 + 点赞 + 收藏，全量计数） =====

    /** 六表全量计数（标量子查询一条出六数；排除父内容已删除 / 未发布的孤儿行） */
    @Select("""
            SELECT
              (SELECT COUNT(*) FROM t_answer_vote v
                 JOIN t_answer a ON a.id = v.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                 JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED')
                                                                        AS answerVotes,
              (SELECT COUNT(*) FROM t_question_comment_vote v
                 JOIN t_question_comment c ON c.id = v.question_comment_id AND c.deleted = 0
                 JOIN t_question q ON q.id = c.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED')
                                                                        AS questionCommentVotes,
              (SELECT COUNT(*) FROM t_comment_vote v
                 JOIN t_comment c ON c.id = v.comment_id AND c.deleted = 0
                 JOIN t_post p ON p.id = c.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED')
                                                                        AS postCommentVotes,
              (SELECT COUNT(*) FROM t_answer_comment_vote v
                 JOIN t_answer_comment c ON c.id = v.answer_comment_id AND c.deleted = 0
                 JOIN t_answer a ON a.id = c.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                 JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED')
                                                                        AS answerCommentVotes,
              (SELECT COUNT(*) FROM t_post_like l
                 JOIN t_post p ON p.id = l.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED') AS likes,
              (SELECT COUNT(*) FROM t_post_favorite f
                 JOIN t_post p ON p.id = f.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED') AS favorites
            """)
    Map<String, Object> engagementTotals();

    /** 近 7 天四类投票合计（UNION ALL 派生表必须带别名，MySQL 1064；排除孤儿行） */
    @Select("""
            SELECT COUNT(*) FROM (
                SELECT v.created_at FROM t_answer_vote v
                  JOIN t_answer a ON a.id = v.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                  JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
                UNION ALL
                SELECT v.created_at FROM t_question_comment_vote v
                  JOIN t_question_comment c ON c.id = v.question_comment_id AND c.deleted = 0
                  JOIN t_question q ON q.id = c.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
                UNION ALL
                SELECT v.created_at FROM t_comment_vote v
                  JOIN t_comment c ON c.id = v.comment_id AND c.deleted = 0
                  JOIN t_post p ON p.id = c.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
                UNION ALL
                SELECT v.created_at FROM t_answer_comment_vote v
                  JOIN t_answer_comment c ON c.id = v.answer_comment_id AND c.deleted = 0
                  JOIN t_answer a ON a.id = c.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                  JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
            ) x WHERE x.created_at >= #{from}
            """)
    long votesWindow7d(@Param("from") LocalDate from);

    @Select("""
            SELECT COUNT(*) FROM t_post_like l
              JOIN t_post p ON p.id = l.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
             WHERE l.created_at >= #{from}
            """)
    long likesWindow7d(@Param("from") LocalDate from);

    @Select("""
            SELECT COUNT(*) FROM t_post_favorite f
              JOIN t_post p ON p.id = f.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
             WHERE f.created_at >= #{from}
            """)
    long favoritesWindow7d(@Param("from") LocalDate from);

    // ===== 趋势两源（第二十五轮；合并进 106 trend） =====

    /** 投票按日（四投票表 UNION ALL，列序一致只选 created_at；派生表必须带别名；排除孤儿行） */
    @Select("""
            SELECT DATE(x.created_at) AS d, COUNT(*) AS c FROM (
                SELECT v.created_at FROM t_answer_vote v
                  JOIN t_answer a ON a.id = v.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                  JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
                UNION ALL
                SELECT v.created_at FROM t_question_comment_vote v
                  JOIN t_question_comment c ON c.id = v.question_comment_id AND c.deleted = 0
                  JOIN t_question q ON q.id = c.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
                UNION ALL
                SELECT v.created_at FROM t_comment_vote v
                  JOIN t_comment c ON c.id = v.comment_id AND c.deleted = 0
                  JOIN t_post p ON p.id = c.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
                UNION ALL
                SELECT v.created_at FROM t_answer_comment_vote v
                  JOIN t_answer_comment c ON c.id = v.answer_comment_id AND c.deleted = 0
                  JOIN t_answer a ON a.id = c.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                  JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED'
            ) x WHERE x.created_at >= #{from} GROUP BY DATE(x.created_at)
            """)
    List<Map<String, Object>> trendVotes(@Param("from") LocalDate from);

    /** 发信按日（SENT 终态行按 sent_at 计；status 字面量与 MailStatus.SENT 逐字一致） */
    @Select("""
            SELECT DATE(sent_at) AS d, COUNT(*) AS c FROM t_email_outbox
            WHERE status = 'SENT' AND sent_at >= #{from} GROUP BY DATE(sent_at)
            """)
    List<Map<String, Object>> trendEmailsSent(@Param("from") LocalDate from);
}

package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * content 域统计 Mapper（治理域运营看板专用的只读聚合，{@code GET /internal/statistics/content}）。
 *
 * <p>垂直拆分后统计不再由治理域跨库直查：涉及的表全部在 content 域白名单内
 * （帖子 / 问题 / 回答 / 三类评论 / 两张浏览日表 / 四类投票 / 点赞 / 收藏），
 * 所以这里可以放心写 {@code @Select}。
 *
 * <p>口径与既有看板逐字一致，不可「顺手优化」：内容存量只计 {@code PUBLISHED}；
 * 评论 / 投票 / 点赞 / 收藏都排除父内容已删除或未发布的孤儿行；帖子趋势按
 * {@code published_at}（审核通过时间）而不是 {@code created_at}。
 *
 * <p>约束：只允许 SELECT；不返回任何正文 / 作者 PII。
 */
@Mapper
public interface ContentStatisticsMapper {

    /**
     * 内容存量（一条标量子查询）。
     *
     * <p>{@code comments} 是三类评论之和，且只有父内容可见才计入——否则「删帖后评论还在计数」
     * 会让看板虚高。{@code pending_reviews} 是帖子 / 问题 / 回答三类待审之和。
     */
    @Select("""
            SELECT
              (SELECT COUNT(*) FROM t_post     WHERE deleted = 0 AND status = 'PUBLISHED') AS posts,
              (SELECT COUNT(*) FROM t_question WHERE deleted = 0 AND status = 'PUBLISHED') AS questions,
              (SELECT COUNT(*) FROM t_answer   WHERE deleted = 0 AND status = 'PUBLISHED') AS answers,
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
                   WHERE qc.deleted = 0))                                                  AS comments,
              (SELECT COUNT(*) FROM t_post     WHERE deleted = 0 AND status = 'PENDING')
            + (SELECT COUNT(*) FROM t_question WHERE deleted = 0 AND status = 'PENDING')
            + (SELECT COUNT(*) FROM t_answer   WHERE deleted = 0 AND status = 'PENDING')   AS pending_reviews
            """)
    Map<String, Object> totals();

    /**
     * 问答质量基数（一条聚合）。
     *
     * <p>用 {@code SUM(CASE WHEN ...)} 而不是 MySQL 的 {@code SUM(boolean)}：
     * 后者在 H2（测试库）不支持布尔求和，写成 CASE 两库同语义。
     */
    @Select("""
            SELECT COUNT(*)                                                        AS total,
                   COALESCE(SUM(CASE WHEN answer_count > 0 THEN 1 ELSE 0 END), 0)  AS answered,
                   COALESCE(SUM(CASE WHEN accepted_answer_id IS NOT NULL THEN 1 ELSE 0 END), 0) AS solved,
                   COALESCE(SUM(answer_count), 0)                                  AS answer_total
            FROM t_question WHERE deleted = 0 AND status = 'PUBLISHED'
            """)
    Map<String, Object> qaSummary();

    /** 平均首答时长（分钟；无已回答问题返回 NULL，null 语义一路贯通到前端「—」） */
    @Select("""
            SELECT ROUND(AVG(TIMESTAMPDIFF(MINUTE, q.created_at, a.first_at)))
            FROM t_question q
            JOIN (SELECT question_id, MIN(created_at) AS first_at FROM t_answer
                  WHERE deleted = 0 AND status = 'PUBLISHED' GROUP BY question_id) a ON a.question_id = q.id
            WHERE q.deleted = 0 AND q.status = 'PUBLISHED'
            """)
    Integer avgFirstAnswerMinutes();

    // ===== 趋势（按日聚合；补零由治理域负责） =====

    /** 帖子按 {@code published_at} 计（审核通过口径：待审 / 未通过不计入发帖量） */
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

    /** 浏览者（含游客）：两表 UNION 先去重，再按日 COUNT DISTINCT viewer_key */
    @Select("""
            SELECT d, COUNT(DISTINCT viewer_key) AS c FROM (
                SELECT view_date AS d, viewer_key FROM t_post_view_daily     WHERE view_date >= #{from}
                UNION
                SELECT view_date AS d, viewer_key FROM t_question_view_daily WHERE view_date >= #{from}
            ) x GROUP BY d
            """)
    List<Map<String, Object>> trendVisitors(@Param("from") LocalDate from);

    /** 登录活跃用户：同一并集只统计 {@code u:} 前缀（游客按 IP 哈希不计） */
    @Select("""
            SELECT d, COUNT(DISTINCT viewer_key) AS c FROM (
                SELECT view_date AS d, viewer_key FROM t_post_view_daily     WHERE view_date >= #{from}
                UNION
                SELECT view_date AS d, viewer_key FROM t_question_view_daily WHERE view_date >= #{from}
            ) x WHERE viewer_key LIKE 'u:%' GROUP BY d
            """)
    List<Map<String, Object>> trendActiveUsers(@Param("from") LocalDate from);

    /** 投票按日（四投票表 UNION ALL；派生表必须带别名，MySQL 1064；排除孤儿行） */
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

    // ===== 互动（四类投票 + 点赞 + 收藏） =====

    /** 六表全量计数（标量子查询一条出六数；排除父内容已删除 / 未发布的孤儿行） */
    @Select("""
            SELECT
              (SELECT COUNT(*) FROM t_answer_vote v
                 JOIN t_answer a ON a.id = v.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                 JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED')
                                                                        AS answer_votes,
              (SELECT COUNT(*) FROM t_question_comment_vote v
                 JOIN t_question_comment c ON c.id = v.question_comment_id AND c.deleted = 0
                 JOIN t_question q ON q.id = c.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED')
                                                                        AS question_comment_votes,
              (SELECT COUNT(*) FROM t_comment_vote v
                 JOIN t_comment c ON c.id = v.comment_id AND c.deleted = 0
                 JOIN t_post p ON p.id = c.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED')
                                                                        AS post_comment_votes,
              (SELECT COUNT(*) FROM t_answer_comment_vote v
                 JOIN t_answer_comment c ON c.id = v.answer_comment_id AND c.deleted = 0
                 JOIN t_answer a ON a.id = c.answer_id AND a.deleted = 0 AND a.status = 'PUBLISHED'
                 JOIN t_question q ON q.id = a.question_id AND q.deleted = 0 AND q.status = 'PUBLISHED')
                                                                        AS answer_comment_votes,
              (SELECT COUNT(*) FROM t_post_like l
                 JOIN t_post p ON p.id = l.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED') AS likes,
              (SELECT COUNT(*) FROM t_post_favorite f
                 JOIN t_post p ON p.id = f.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED') AS favorites
            """)
    Map<String, Object> engagementTotals();

    /** 近 7 天四类投票合计（UNION ALL 派生表必须带别名；排除孤儿行） */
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
}

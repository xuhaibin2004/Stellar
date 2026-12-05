package com.stellarloft.identity.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 排行榜 Mapper（只读查询，全部落在本域 {@code t_user}）。
 *
 * <p><b>历史演进</b>：采纳榜原先直接 {@code JOIN content} 域的 {@code t_answer}，
 * 属于物理拆库前遗留的跨库直查。V56 起 {@code t_user.accepted_answer_count} 由
 * content-service 采纳链路经 Outbox 异步维护，本 Mapper 只读本域计数列——
 * identity 域因此对 content 域零跨库表依赖。
 *
 * <p>约束：只允许 SELECT；显式 {@code deleted = 0}；不返回 email / phone 等隐私字段。
 */
@Mapper
public interface LeaderboardMapper {

    /**
     * 采纳榜：按 {@code t_user.accepted_answer_count} 倒序，排除已删除与封禁用户；
     * 列名按 MyBatis 驼峰映射起别名（userId / avatarUrl 等），与历史返回结构保持一致。
     */
    @Select("""
            SELECT u.id                   AS userId,
                   u.nickname             AS nickname,
                   u.avatar_url           AS avatarUrl,
                   u.role                 AS role,
                   u.reputation           AS reputation,
                   u.accepted_answer_count AS metric
            FROM t_user u
            WHERE u.deleted = 0 AND u.status <> 'BANNED' AND u.accepted_answer_count > 0
            ORDER BY u.accepted_answer_count DESC, u.id ASC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> acceptedTop(@Param("limit") int limit);
}

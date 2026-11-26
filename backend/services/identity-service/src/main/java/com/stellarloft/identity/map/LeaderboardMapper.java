package com.stellarloft.identity.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 排行榜 Mapper（采纳榜的只读聚合 SQL）。
 *
 * <p><b>模块边界例外（与 statistics 同口径，写进 backend/README）</b>：user 模块不得依赖 qa
 * （依赖方向是 qa → user），采纳榜只能在本 Mapper 里写只读 @Select 直接读 t_answer。
 * 约束：只允许 SELECT；显式 deleted = 0；不返回 email / phone 等隐私字段。
 */
@Mapper
public interface LeaderboardMapper {

    /**
     * 采纳榜：按回答的采纳标记聚合（只统计未删除且被采纳的回答），排除封禁用户；
     * 列名按 MyBatis 驼峰映射起别名（userId / avatarUrl 等）。
     */
    @Select("""
            SELECT u.id         AS userId,
                   u.nickname   AS nickname,
                   u.avatar_url AS avatarUrl,
                   u.role       AS role,
                   u.reputation AS reputation,
                   COUNT(a.id)  AS metric
            FROM t_answer a
            JOIN t_user u ON u.id = a.author_id
            WHERE a.deleted = 0 AND a.is_accepted = 1
              AND u.deleted = 0 AND u.status <> 'BANNED'
            GROUP BY u.id, u.nickname, u.avatar_url, u.role, u.reputation
            ORDER BY metric DESC, u.id ASC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> acceptedTop(@Param("limit") int limit);
}
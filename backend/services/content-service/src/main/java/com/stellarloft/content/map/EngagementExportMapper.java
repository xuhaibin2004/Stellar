package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 互动域账号导出只读 Mapper（engagement 分区，点赞与收藏）。 */
@Mapper
public interface EngagementExportMapper {

    @Select("""
            SELECT 'LIKE' AS type, post_id AS target_id, created_at
            FROM t_post_like WHERE user_id = #{userId}
            UNION ALL
            SELECT 'FAVORITE' AS type, post_id AS target_id, created_at
            FROM t_post_favorite WHERE user_id = #{userId}
            ORDER BY created_at
            """)
    List<Map<String, Object>> engagement(@Param("userId") Long userId);
}
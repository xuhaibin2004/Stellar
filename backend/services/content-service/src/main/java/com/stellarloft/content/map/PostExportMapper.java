package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 文章域账号导出只读 Mapper（posts 分区）。 */
@Mapper
public interface PostExportMapper {

    @Select("""
            SELECT id, board_id, title, summary, content_md, status, view_count,
                   comment_count, like_count, favorite_count, is_pinned, is_featured,
                   published_at, created_at, updated_at, deleted
            FROM t_post WHERE author_id = #{userId} ORDER BY created_at, id
            """)
    List<Map<String, Object>> posts(@Param("userId") Long userId);
}
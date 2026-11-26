package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 问答域问题账号导出只读 Mapper（questions 分区）。 */
@Mapper
public interface QuestionExportMapper {

    @Select("""
            SELECT id, board_id, title, summary, content_md, status, accepted_answer_id,
                   answer_count, view_count, hot_score, created_at, updated_at, deleted
            FROM t_question WHERE author_id = #{userId} ORDER BY created_at, id
            """)
    List<Map<String, Object>> questions(@Param("userId") Long userId);
}
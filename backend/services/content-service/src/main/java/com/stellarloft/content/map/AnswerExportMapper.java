package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 问答域回答账号导出只读 Mapper（answers 分区）。 */
@Mapper
public interface AnswerExportMapper {

    @Select("""
            SELECT id, question_id, content_md, status, is_accepted,
                   upvote_count, downvote_count, comment_count,
                   created_at, updated_at, deleted
            FROM t_answer WHERE author_id = #{userId} ORDER BY created_at, id
            """)
    List<Map<String, Object>> answers(@Param("userId") Long userId);
}
package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 投票账号导出只读 Mapper（votes 分区，四类投票 UNION ALL）。 */
@Mapper
public interface VoteExportMapper {

    @Select("""
            SELECT 'ANSWER' AS type, id, answer_id AS target_id, value, created_at, updated_at
            FROM t_answer_vote WHERE user_id = #{userId}
            UNION ALL
            SELECT 'ANSWER_COMMENT' AS type, id, answer_comment_id AS target_id, value, created_at, updated_at
            FROM t_answer_comment_vote WHERE user_id = #{userId}
            UNION ALL
            SELECT 'QUESTION_COMMENT' AS type, id, question_comment_id AS target_id, value, created_at, updated_at
            FROM t_question_comment_vote WHERE user_id = #{userId}
            UNION ALL
            SELECT 'POST_COMMENT' AS type, id, comment_id AS target_id, value, created_at, updated_at
            FROM t_comment_vote WHERE user_id = #{userId}
            ORDER BY created_at, id
            """)
    List<Map<String, Object>> votes(@Param("userId") Long userId);
}
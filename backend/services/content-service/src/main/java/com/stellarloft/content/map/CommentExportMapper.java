package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 评论账号导出只读 Mapper（comments 分区，三类评论 UNION ALL）。 */
@Mapper
public interface CommentExportMapper {

    @Select("""
            SELECT 'POST' AS type, id, post_id AS target_id, root_id, parent_id, reply_to_user_id,
                   content, upvote_count, downvote_count, created_at, updated_at, deleted
            FROM t_comment WHERE author_id = #{userId}
            UNION ALL
            SELECT 'ANSWER' AS type, id, answer_id AS target_id, root_id, parent_id, reply_to_user_id,
                   content, upvote_count, downvote_count, created_at, updated_at, deleted
            FROM t_answer_comment WHERE author_id = #{userId}
            UNION ALL
            SELECT 'QUESTION' AS type, id, question_id AS target_id, root_id, parent_id, reply_to_user_id,
                   content, upvote_count, downvote_count, created_at, updated_at, deleted
            FROM t_question_comment WHERE author_id = #{userId}
            ORDER BY created_at, id
            """)
    List<Map<String, Object>> comments(@Param("userId") Long userId);
}
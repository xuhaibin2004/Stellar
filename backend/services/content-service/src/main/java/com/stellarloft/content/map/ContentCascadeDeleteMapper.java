package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ContentCascadeDeleteMapper {

    @Select("""
            WITH RECURSIVE tree(id) AS (
                SELECT id FROM t_comment WHERE id = #{commentId} AND deleted = 0
                UNION
                SELECT c.id FROM t_comment c JOIN tree t
                ON c.parent_id = t.id
                WHERE c.deleted = 0
            )
            SELECT id FROM tree ORDER BY id
            """)
    List<Long> selectPostCommentTree(@Param("commentId") Long commentId);

    @Select("""
            WITH RECURSIVE tree(id) AS (
                SELECT id FROM t_answer_comment WHERE id = #{commentId} AND deleted = 0
                UNION
                SELECT c.id FROM t_answer_comment c JOIN tree t
                ON c.parent_id = t.id
                WHERE c.deleted = 0
            )
            SELECT id FROM tree ORDER BY id
            """)
    List<Long> selectAnswerCommentTree(@Param("commentId") Long commentId);

    @Select("""
            WITH RECURSIVE tree(id) AS (
                SELECT id FROM t_question_comment WHERE id = #{commentId} AND deleted = 0
                UNION
                SELECT c.id FROM t_question_comment c JOIN tree t
                ON c.parent_id = t.id
                WHERE c.deleted = 0
            )
            SELECT id FROM tree ORDER BY id
            """)
    List<Long> selectQuestionCommentTree(@Param("commentId") Long commentId);
}

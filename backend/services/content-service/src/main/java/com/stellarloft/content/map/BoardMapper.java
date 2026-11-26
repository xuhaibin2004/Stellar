package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.Board;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 板块表 Mapper。仅 BoardServiceImpl 使用；其他层请走 {@code BoardService}。
 */
public interface BoardMapper extends BaseMapper<Board> {

    @Select("SELECT * FROM t_board WHERE id = #{boardId} FOR UPDATE")
    Board selectByIdForUpdate(@Param("boardId") Long boardId);

    /** 原子调整板块发帖数（delta 可正可负，结果不为负） */
    @Update("UPDATE t_board SET post_count = GREATEST(post_count + #{delta}, 0) WHERE id = #{boardId}")
    int adjustPostCount(@Param("boardId") Long boardId, @Param("delta") int delta);

    /** 原子调整板块问题数（delta 可正可负，结果不为负） */
    @Update("UPDATE t_board SET question_count = GREATEST(question_count + #{delta}, 0) WHERE id = #{boardId}")
    int adjustQuestionCount(@Param("boardId") Long boardId, @Param("delta") int delta);
}

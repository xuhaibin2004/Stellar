package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.AnswerComment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 回答评论 Mapper。仅 qa.comment 子包内部使用。
 *
 * <p>回复批量加载与计数都用 LambdaQueryWrapper 完成（root_id IN (...) / eq root_id），
 * 不写自定义 SQL，逻辑删除条件由 MyBatis-Plus 自动附加。
 */
@Mapper
public interface AnswerCommentMapper extends BaseMapper<AnswerComment> {

    /** 以悲观排他锁读取评论行；回复必须先锁顶级评论，再锁自身，统一删除锁序。 */
    @Select("SELECT * FROM t_answer_comment WHERE id = #{commentId} AND deleted = 0 FOR UPDATE")
    AnswerComment selectByIdForUpdate(@Param("commentId") Long commentId);

    /** 投票计数原子调整（第二十二轮）；GREATEST 下限钳制防负数；deleted = 0 显式携带（@Update 不会自动带逻辑删除） */
    @Update("UPDATE t_answer_comment SET upvote_count = GREATEST(upvote_count + #{upDelta}, 0), "
            + "downvote_count = GREATEST(downvote_count + #{downDelta}, 0) "
            + "WHERE id = #{commentId} AND deleted = 0")
    int adjustVoteCount(@Param("commentId") Long commentId,
                        @Param("upDelta") int upDelta, @Param("downDelta") int downDelta);
}

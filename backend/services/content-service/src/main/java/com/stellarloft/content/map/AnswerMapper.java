package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.Answer;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 回答表 Mapper。仅 qa 模块内部使用。
 */
public interface AnswerMapper extends BaseMapper<Answer> {

    /** 以悲观排他锁读取回答行；所有回答状态迁移先锁问题、再锁回答。 */
    @Select("SELECT * FROM t_answer WHERE id = #{answerId} AND deleted = 0 FOR UPDATE")
    Answer selectByIdForUpdate(@Param("answerId") Long answerId);

    @Select("SELECT a.* FROM t_answer a JOIN t_question qn ON qn.id = a.question_id "
            + "WHERE a.id = #{answerId} AND a.deleted = 0 AND qn.deleted = 0 "
            + "AND qn.status = 'PUBLISHED' "
            + "AND ((" + ContentVisibility.ANSWER_AUTHOR + ") OR a.author_id = #{viewerId}) "
            + "AND ((" + ContentVisibility.QUESTION_AUTHOR + ") OR qn.author_id = #{viewerId})")
    Answer selectVisibleById(@Param("answerId") Long answerId, @Param("viewerId") Long viewerId);

    /**
     * 设置 / 复位采纳标记。
     * 切换采纳时对旧回答置 0、新回答置 1，与 t_question.accepted_answer_id 在同一事务内完成。
     */
    @Update("UPDATE t_answer SET is_accepted = #{accepted} WHERE id = #{answerId} AND deleted = 0")
    int setAccepted(@Param("answerId") Long answerId, @Param("accepted") int accepted);

    /** 投票计数原子调整（第十七轮）；GREATEST 下限钳制防负数；deleted = 0 显式携带（@Update 不会自动带逻辑删除） */
    @Update("UPDATE t_answer SET upvote_count = GREATEST(upvote_count + #{upDelta}, 0), "
            + "downvote_count = GREATEST(downvote_count + #{downDelta}, 0) "
            + "WHERE id = #{answerId} AND deleted = 0")
    int adjustVoteCount(@Param("answerId") Long answerId,
                        @Param("upDelta") int upDelta, @Param("downDelta") int downDelta);

    /** 评论计数原子调整（第十八轮）；GREATEST 下限钳制防负数；deleted = 0 显式携带 */
    @Update("UPDATE t_answer SET comment_count = GREATEST(comment_count + #{delta}, 0) "
            + "WHERE id = #{answerId} AND deleted = 0")
    int adjustCommentCount(@Param("answerId") Long answerId, @Param("delta") int delta);
}

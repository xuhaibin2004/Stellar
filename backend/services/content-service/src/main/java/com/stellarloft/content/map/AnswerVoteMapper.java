package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.AnswerVote;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 回答投票 Mapper。仅 qa 模块内部使用。
 *
 * <p>六条条件 SQL 保证并发下计数与行状态一致：INSERT IGNORE 幂等插入、
 * 条件 UPDATE 只对反向票生效（切换）、条件 DELETE 只删对应方向（幂等取消）。
 * 唯一键 uk_answer_user 是一人一票的最终防线。
 */
public interface AnswerVoteMapper extends BaseMapper<AnswerVote> {

    /** 幂等插入赞同票；已存在（任意方向）返回 0 */
    @Insert("INSERT IGNORE INTO t_answer_vote (id, answer_id, user_id, value) "
            + "VALUES (#{id}, #{answerId}, #{userId}, 1)")
    int insertUpvoteIfAbsent(@Param("id") Long id, @Param("answerId") Long answerId, @Param("userId") Long userId);

    /** 反对 → 赞同 切换；不是反对票返回 0 */
    @Update("UPDATE t_answer_vote SET value = 1 WHERE answer_id = #{answerId} AND user_id = #{userId} AND value = -1")
    int switchToUpvote(@Param("answerId") Long answerId, @Param("userId") Long userId);

    /** 删除赞同票；没有赞同票返回 0（幂等取消） */
    @Delete("DELETE FROM t_answer_vote WHERE answer_id = #{answerId} AND user_id = #{userId} AND value = 1")
    int deleteUpvote(@Param("answerId") Long answerId, @Param("userId") Long userId);

    /** 幂等插入反对票；已存在（任意方向）返回 0 */
    @Insert("INSERT IGNORE INTO t_answer_vote (id, answer_id, user_id, value) "
            + "VALUES (#{id}, #{answerId}, #{userId}, -1)")
    int insertDownvoteIfAbsent(@Param("id") Long id, @Param("answerId") Long answerId, @Param("userId") Long userId);

    /** 赞同 → 反对 切换；不是赞同票返回 0 */
    @Update("UPDATE t_answer_vote SET value = -1 WHERE answer_id = #{answerId} AND user_id = #{userId} AND value = 1")
    int switchToDownvote(@Param("answerId") Long answerId, @Param("userId") Long userId);

    /** 删除反对票；没有反对票返回 0（幂等取消） */
    @Delete("DELETE FROM t_answer_vote WHERE answer_id = #{answerId} AND user_id = #{userId} AND value = -1")
    int deleteDownvote(@Param("answerId") Long answerId, @Param("userId") Long userId);
}
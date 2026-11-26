package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.QuestionCommentVote;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 问题评论投票 Mapper：物理删除；幂等与切换全部靠条件 SQL（逐条镜像 {@code AnswerCommentVoteMapper}）。
 */
@Mapper
public interface QuestionCommentVoteMapper extends BaseMapper<QuestionCommentVote> {

    /** 幂等插入赞同票；已存在（任意方向）返回 0 */
    @Insert("INSERT IGNORE INTO t_question_comment_vote (id, question_comment_id, user_id, value) "
            + "VALUES (#{id}, #{commentId}, #{userId}, 1)")
    int insertUpvoteIfAbsent(@Param("id") Long id, @Param("commentId") Long commentId, @Param("userId") Long userId);

    /** 反对 → 赞同 切换；不是反对票返回 0 */
    @Update("UPDATE t_question_comment_vote SET value = 1 WHERE question_comment_id = #{commentId} "
            + "AND user_id = #{userId} AND value = -1")
    int switchToUpvote(@Param("commentId") Long commentId, @Param("userId") Long userId);

    /** 删除赞同票；没有赞同票返回 0（幂等取消） */
    @Delete("DELETE FROM t_question_comment_vote WHERE question_comment_id = #{commentId} "
            + "AND user_id = #{userId} AND value = 1")
    int deleteUpvote(@Param("commentId") Long commentId, @Param("userId") Long userId);

    /** 幂等插入反对票；已存在（任意方向）返回 0 */
    @Insert("INSERT IGNORE INTO t_question_comment_vote (id, question_comment_id, user_id, value) "
            + "VALUES (#{id}, #{commentId}, #{userId}, -1)")
    int insertDownvoteIfAbsent(@Param("id") Long id, @Param("commentId") Long commentId, @Param("userId") Long userId);

    /** 赞同 → 反对 切换；不是赞同票返回 0 */
    @Update("UPDATE t_question_comment_vote SET value = -1 WHERE question_comment_id = #{commentId} "
            + "AND user_id = #{userId} AND value = 1")
    int switchToDownvote(@Param("commentId") Long commentId, @Param("userId") Long userId);

    /** 删除反对票；没有反对票返回 0（幂等取消） */
    @Delete("DELETE FROM t_question_comment_vote WHERE question_comment_id = #{commentId} "
            + "AND user_id = #{userId} AND value = -1")
    int deleteDownvote(@Param("commentId") Long commentId, @Param("userId") Long userId);
}
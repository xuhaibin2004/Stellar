package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.Question;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.stellarloft.content.service.QuestionViewService;
import com.stellarloft.content.domain.service.QuestionHotScore;

/**
 * 问题表 Mapper。仅 qa 模块内部使用。
 *
 * <p>计数类 SQL 与帖子保持一致的口径：一条语句同时调整「业务计数」与 hot_score，
 * 并用 GREATEST(..., 0) 兜底不为负，避免「读-改-写」在并发下丢更新。
 * 权重常量见 {@link com.stellarloft.content.domain.service.QuestionHotScore}（浏览 1 / 回答 20 / 采纳 50）。
 */
public interface QuestionMapper extends BaseMapper<Question> {

    /**
     * 浏览数 +1 且热度 +1（仅「当天首次浏览」时由 QuestionViewService 调用）。
     * 只更新未删除的行：问题被删后不再计数。
     */
    @Update("UPDATE t_question SET view_count = view_count + 1, hot_score = hot_score + 1 "
            + "WHERE id = #{questionId} AND deleted = 0")
    int incrementViewCountAndHotScore(@Param("questionId") Long questionId);

    /**
     * 浏览数批量回刷：把 Redis 聚合的当日增量一次性写回，浏览数与热度同时 +delta。
     * 由 {@code ViewFlushJob} 周期调用，把「每次浏览一次 UPDATE」压成「每批一次 UPDATE」。
     */
    @Update("UPDATE t_question SET view_count = view_count + #{delta}, hot_score = hot_score + #{delta} "
            + "WHERE id = #{questionId} AND deleted = 0")
    int addViewCountAndHotScore(@Param("questionId") Long questionId, @Param("delta") long delta);

    /** 回答数调整，同时热度 += 20 * delta（提问 +1 / 删除回答 -1） */
    @Update("UPDATE t_question SET answer_count = GREATEST(answer_count + #{delta}, 0), "
            + "hot_score = GREATEST(hot_score + #{delta} * 20, 0) WHERE id = #{questionId} AND deleted = 0")
    int adjustAnswerCount(@Param("questionId") Long questionId, @Param("delta") int delta);

    /** 仅调整热度（采纳 / 取消采纳 ±50），不与业务计数耦合 */
    @Update("UPDATE t_question SET hot_score = GREATEST(hot_score + #{delta}, 0) "
            + "WHERE id = #{questionId} AND deleted = 0")
    int adjustHotScore(@Param("questionId") Long questionId, @Param("delta") int delta);

    /** 评论计数原子调整（第二十一轮）；GREATEST 下限钳制防负数；deleted = 0 显式携带 */
    @Update("UPDATE t_question SET comment_count = GREATEST(comment_count + #{delta}, 0) "
            + "WHERE id = #{questionId} AND deleted = 0")
    int adjustCommentCount(@Param("questionId") Long questionId, @Param("delta") int delta);

    /** 清空采纳标记（删除已采纳的回答时调用），与 answer.is_accepted 的复位同事务 */
    @Update("UPDATE t_question SET accepted_answer_id = NULL WHERE id = #{questionId} AND deleted = 0")
    int clearAcceptedAnswer(@Param("questionId") Long questionId);

    /** 锁定问题主行，用于采纳/切换采纳/删问题级联保持「先问题后回答」统一锁序（ERR-01） */
    @Select("SELECT * FROM t_question WHERE id = #{questionId} AND deleted = 0 FOR UPDATE")
    Question selectByIdForUpdate(@Param("questionId") Long questionId);

    @Select("SELECT * FROM t_question WHERE id = #{questionId} AND deleted = 0 AND ("
            + ContentVisibility.ACTIVE_AUTHOR + " OR author_id = #{viewerId})")
    Question selectVisibleById(@Param("questionId") Long questionId, @Param("viewerId") Long viewerId);

}

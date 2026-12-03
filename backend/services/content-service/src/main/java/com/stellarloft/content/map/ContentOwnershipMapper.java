package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

/**
 * 含软删行的内容归属查询（申诉取证专用）。
 *
 * <p><b>这是全仓唯一刻意绕过 {@code @TableLogic} 的读取入口</b>，因此：
 * <ul>
 *   <li>全部方法必须是 {@code @Select}，由 {@code CrossDomainReadOnlyMapperTest} 同口径约束；</li>
 *   <li>只允许出现在 {@code InternalModerationTargetController} 的 {@code /ownership} 端点，
 *       <b>严禁</b>被列表、详情、搜索等面向用户的查询复用（会把已删除内容重新暴露）；</li>
 *   <li>只 select {@code author_id} 与 {@code deleted}，不 select 标题 / 正文 / 状态。</li>
 * </ul>
 *
 * <p>MyBatis-Plus 的逻辑删除只作用于自动生成的 SQL 与 Wrapper，手写 {@code @Select}
 * 不会被追加 {@code deleted = 0}——这正是本 Mapper 能读到已删除行的原因。
 */
public interface ContentOwnershipMapper {

    @Results(id = "contentOwnership", value = {
            @Result(column = "author_id", property = "authorId"),
            @Result(column = "deleted", property = "deleted")
    })
    @Select("SELECT author_id, deleted FROM t_post WHERE id = #{targetId}")
    ContentOwnershipRow selectPostOwnership(@Param("targetId") Long targetId);

    @ResultMap("contentOwnership")
    @Select("SELECT author_id, deleted FROM t_question WHERE id = #{targetId}")
    ContentOwnershipRow selectQuestionOwnership(@Param("targetId") Long targetId);

    @ResultMap("contentOwnership")
    @Select("SELECT author_id, deleted FROM t_answer WHERE id = #{targetId}")
    ContentOwnershipRow selectAnswerOwnership(@Param("targetId") Long targetId);

    @ResultMap("contentOwnership")
    @Select("SELECT author_id, deleted FROM t_comment WHERE id = #{targetId}")
    ContentOwnershipRow selectCommentOwnership(@Param("targetId") Long targetId);

    @ResultMap("contentOwnership")
    @Select("SELECT author_id, deleted FROM t_answer_comment WHERE id = #{targetId}")
    ContentOwnershipRow selectAnswerCommentOwnership(@Param("targetId") Long targetId);

    @ResultMap("contentOwnership")
    @Select("SELECT author_id, deleted FROM t_question_comment WHERE id = #{targetId}")
    ContentOwnershipRow selectQuestionCommentOwnership(@Param("targetId") Long targetId);
}

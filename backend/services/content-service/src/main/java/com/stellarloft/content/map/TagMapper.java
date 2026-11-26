package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.Tag;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.stellarloft.content.service.TagService;

/**
 * 标签表 Mapper。仅 content 模块内部使用，其他模块请走 TagService。
 */
public interface TagMapper extends BaseMapper<Tag> {

    @Select("SELECT * FROM t_tag WHERE id = #{tagId} FOR UPDATE")
    Tag selectByIdForUpdate(@Param("tagId") Long tagId);

    @Select("SELECT EXISTS(SELECT 1 FROM t_post_tag pt JOIN t_post p ON p.id = pt.post_id "
            + "WHERE pt.tag_id = #{tagId} AND p.deleted = 0) "
            + "OR EXISTS(SELECT 1 FROM t_question_tag qt JOIN t_question q ON q.id = qt.question_id "
            + "WHERE qt.tag_id = #{tagId} AND q.deleted = 0)")
    boolean hasContentRelations(@Param("tagId") Long tagId);

    /** 原子调整标签关联帖子数（delta 可正可负，结果不为负） */
    @Update("UPDATE t_tag SET post_count = GREATEST(post_count + #{delta}, 0) WHERE id = #{tagId}")
    int adjustPostCount(@Param("tagId") Long tagId, @Param("delta") int delta);

    /** 原子调整标签关联问题数（delta 可正可负，结果不为负） */
    @Update("UPDATE t_tag SET question_count = GREATEST(question_count + #{delta}, 0) WHERE id = #{tagId}")
    int adjustQuestionCount(@Param("tagId") Long tagId, @Param("delta") int delta);

    // ===== 审核运营轮次新增：标签合并的计数重算（COUNT 重算而非增量，防历史漂移） =====

    /** 重算标签的帖子计数：只统计 PUBLISHED / HIDDEN 且未删除的帖子（与公开口径一致） */
    @Update("""
            UPDATE t_tag t SET t.post_count = (
                SELECT COUNT(*) FROM t_post_tag pt JOIN t_post p ON p.id = pt.post_id
                WHERE pt.tag_id = #{tagId} AND p.deleted = 0 AND p.status IN ('PUBLISHED','HIDDEN')
            ) WHERE t.id = #{tagId}
            """)
    int recountPostCount(@Param("tagId") Long tagId);

    /** 重算标签的问题计数：只统计 PUBLISHED / HIDDEN 且未删除的问题 */
    @Update("""
            UPDATE t_tag t SET t.question_count = (
                SELECT COUNT(*) FROM t_question_tag qt JOIN t_question q ON q.id = qt.question_id
                WHERE qt.tag_id = #{tagId} AND q.deleted = 0 AND q.status IN ('PUBLISHED','HIDDEN')
            ) WHERE t.id = #{tagId}
            """)
    int recountQuestionCount(@Param("tagId") Long tagId);
}

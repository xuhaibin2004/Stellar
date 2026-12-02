package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.Tag;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

/**
 * 标签表 Mapper。仅 content 模块内部使用，其他模块请走 TagService。
 *
 * <p>启停列 {@code is_active} 与 {@code description} / {@code updated_at} 由 V51 引入；
 * 关注人数 {@code follower_count} 由 V52 引入（标签关注轮次）。过滤条件一律写成完整布尔表达式
 * （{@code AND is_active = 1}），不依赖 MyBatis-Plus 的条件包装器。
 */
public interface TagMapper extends BaseMapper<Tag> {

    /** 事务内锁定标签行：改名 / 启停 / 别名增删 / 删除都先拿这把行锁，再做 I1 双表校验 */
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

    /**
     * 原子调整关注人数（delta 可正可负，结果不为负；标签关注轮次 V52 新增）。
     *
     * <p>只在「关注关系真的写入 / 真的删除」之后调用，否则计数会漂移；合并与账号清理不用它，用
     * {@link #recountFollowerCount} 重算。
     */
    @Update("UPDATE t_tag SET follower_count = GREATEST(follower_count + #{delta}, 0) WHERE id = #{tagId}")
    int adjustFollowerCount(@Param("tagId") Long tagId, @Param("delta") int delta);

    /** 重算关注人数（合并 / 账号清理后调用）：COUNT 而非增量，防历史漂移 */
    @Update("UPDATE t_tag t SET t.follower_count = "
            + "(SELECT COUNT(*) FROM t_tag_follow f WHERE f.tag_id = #{tagId}) WHERE t.id = #{tagId}")
    int recountFollowerCount(@Param("tagId") Long tagId);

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

    // ===== 标签治理轮次（V51）新增 =====

    /**
     * 一次重算三个计数（合并后调用）：帖子 / 问题口径与 {@link #recountPostCount} /
     * {@link #recountQuestionCount} 完全一致，关注人数口径与 {@link #recountFollowerCount} 一致，
     * 合成一条 UPDATE 避免多次往返与中间态。
     */
    @Update("""
            UPDATE t_tag t SET
                t.post_count = (
                    SELECT COUNT(*) FROM t_post_tag pt JOIN t_post p ON p.id = pt.post_id
                    WHERE pt.tag_id = #{tagId} AND p.deleted = 0 AND p.status IN ('PUBLISHED','HIDDEN')
                ),
                t.question_count = (
                    SELECT COUNT(*) FROM t_question_tag qt JOIN t_question q ON q.id = qt.question_id
                    WHERE qt.tag_id = #{tagId} AND q.deleted = 0 AND q.status IN ('PUBLISHED','HIDDEN')
                ),
                t.follower_count = (
                    SELECT COUNT(*) FROM t_tag_follow f WHERE f.tag_id = #{tagId}
                )
            WHERE t.id = #{tagId}
            """)
    int recountAllCounts(@Param("tagId") Long tagId);

    /** 前台热门 / 联想：只取启用标签，按 (post_count + question_count) 降序、id 升序 */
    @Select("""
            <script>
            SELECT id, name, post_count, question_count, follower_count, is_active, description, created_at, updated_at
            FROM t_tag
            WHERE is_active = 1
            <if test="pattern != null">
              AND name LIKE #{pattern}
            </if>
            ORDER BY (post_count + question_count) DESC, id ASC
            LIMIT #{limit}
            </script>
            """)
    List<Tag> selectActiveHot(@Param("pattern") String pattern, @Param("limit") int limit);

    /** 名称精确匹配（大小写不敏感由排序规则保证），返回全部命中行 */
    @Select("""
            <script>
            SELECT id, name, post_count, question_count, follower_count, is_active, description, created_at, updated_at
            FROM t_tag
            WHERE name IN
            <foreach collection="names" item="name" open="(" separator="," close=")">
              #{name}
            </foreach>
            </script>
            """)
    List<Tag> selectByNames(@Param("names") Collection<String> names);

    /** 标签名是否已被占用（I1 标签名一侧）；{@code excludeTagId} 用于改名时排除自身 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_tag
            WHERE name = #{name}
            <if test="excludeTagId != null"> AND id &lt;&gt; #{excludeTagId}</if>
            </script>
            """)
    int countByName(@Param("name") String name, @Param("excludeTagId") Long excludeTagId);

    /**
     * 后台分页：{@code active} 为 null 表示不限启停；keyword 同时匹配名称与别名
     * （别名走 EXISTS，避免 JOIN 出重复行）；排序口径与前台热门一致。
     */
    @Select("""
            <script>
            SELECT id, name, post_count, question_count, follower_count, is_active, description, created_at, updated_at
            FROM t_tag t
            <where>
              <if test="active != null"> AND t.is_active = #{active}</if>
              <if test="pattern != null">
                AND (t.name LIKE #{pattern}
                     OR EXISTS (SELECT 1 FROM t_tag_alias a WHERE a.tag_id = t.id AND a.alias LIKE #{pattern}))
              </if>
            </where>
            ORDER BY (t.post_count + t.question_count) DESC, t.id ASC
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<Tag> selectAdminPage(@Param("active") Integer active, @Param("pattern") String pattern,
                              @Param("offset") int offset, @Param("limit") int limit);

    /** 后台分页总数：过滤条件与 {@link #selectAdminPage} 逐字一致 */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_tag t
            <where>
              <if test="active != null"> AND t.is_active = #{active}</if>
              <if test="pattern != null">
                AND (t.name LIKE #{pattern}
                     OR EXISTS (SELECT 1 FROM t_tag_alias a WHERE a.tag_id = t.id AND a.alias LIKE #{pattern}))
              </if>
            </where>
            </script>
            """)
    int countAdminPage(@Param("active") Integer active, @Param("pattern") String pattern);
}

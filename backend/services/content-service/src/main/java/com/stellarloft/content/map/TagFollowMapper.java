package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.entity.TagFollow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 标签关注表 Mapper（标签关注轮次 V52 新增）。仅 content 模块内部使用，其他模块请走 TagFollowService。
 *
 * <p>两条读口径要分清：
 * <ul>
 *   <li>{@link #selectActiveTagIdsByUser}：<b>关注流</b>用，只取<b>启用</b>标签——停用标签下的内容
 *       不应再被「关注」这个入口带出来；</li>
 *   <li>{@link #selectFollowingTags}：<b>我的关注列表</b>用，<b>包含停用标签</b>（带 {@code is_active}），
 *       否则用户看不到、也就无法取关一个已被停用的标签。</li>
 * </ul>
 */
public interface TagFollowMapper extends BaseMapper<TagFollow> {

    /**
     * 事务内锁定该用户的全部关注行。
     *
     * <p>InnoDB 在 RR 隔离级别下会对 {@code user_id} 索引区间加 next-key 锁，同一用户的并发关注被串行化，
     * 所以「先查数量再插入」不会因为并发而突破上限（设计文档 7.3 第 2 步）。锁的是本域表，不是 {@code t_user}。
     *
     * @return 该用户已关注的全部标签 ID（用于顺带判断「是否已关注」）
     */
    @Select("SELECT tag_id FROM t_tag_follow WHERE user_id = #{userId} FOR UPDATE")
    List<Long> selectTagIdsByUserForUpdate(@Param("userId") Long userId);

    /** 是否已关注（标签详情回显 {@code following} 用） */
    @Select("SELECT COUNT(*) FROM t_tag_follow WHERE user_id = #{userId} AND tag_id = #{tagId}")
    int countByUserAndTag(@Param("userId") Long userId, @Param("tagId") Long tagId);

    /** 取关：返回影响行数，调用方只在 == 1 时扣减 {@code follower_count} */
    @Delete("DELETE FROM t_tag_follow WHERE user_id = #{userId} AND tag_id = #{tagId}")
    int deleteByUserAndTag(@Param("userId") Long userId, @Param("tagId") Long tagId);

    /** 删除某标签的全部关注行（删除空标签 / 合并源标签时联动） */
    @Delete("DELETE FROM t_tag_follow WHERE tag_id = #{tagId}")
    int deleteByTagId(@Param("tagId") Long tagId);

    /** 删除某用户的全部关注行（账号注销清理） */
    @Delete("DELETE FROM t_tag_follow WHERE user_id = #{userId}")
    int deleteByUserId(@Param("userId") Long userId);

    /**
     * 关注流：我关注的<b>启用</b>标签 ID（停用标签不参与匹配，与搜索按标签匹配的口径一致）。
     * 上限由 {@link TagFollow#MAX_FOLLOWING} 保证，调用方直接用来拼 {@code IN} 参数。
     */
    @Select("SELECT tf.tag_id FROM t_tag_follow tf JOIN t_tag t ON t.id = tf.tag_id AND t.is_active = 1 "
            + "WHERE tf.user_id = #{userId} ORDER BY tf.tag_id ASC")
    List<Long> selectActiveTagIdsByUser(@Param("userId") Long userId);

    /** 某标签的关注者用户 ID（合并时补插目标标签缺失的关注者用） */
    @Select("SELECT user_id FROM t_tag_follow WHERE tag_id = #{tagId} ORDER BY user_id ASC")
    List<Long> selectUserIdsByTag(@Param("tagId") Long tagId);

    /**
     * 我关注的标签（<b>含停用</b>），按关注时间倒序、ID 倒序稳定排序。
     *
     * <p>显式列出 {@code t_tag} 的全部列（不写 {@code t.*}）：返回的是 {@link Tag} 实体，
     * 列名必须与实体属性一一对应。
     */
    @Select("""
            <script>
            SELECT t.id, t.name, t.post_count, t.question_count, t.follower_count,
                   t.is_active, t.description, t.created_at, t.updated_at
            FROM t_tag_follow tf
            JOIN t_tag t ON t.id = tf.tag_id
            WHERE tf.user_id = #{userId}
            ORDER BY tf.created_at DESC, tf.id DESC
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<Tag> selectFollowingTags(@Param("userId") Long userId,
                                  @Param("offset") int offset, @Param("limit") int limit);

    /** 我关注的标签总数（与 {@link #selectFollowingTags} 同口径，含停用） */
    @Select("SELECT COUNT(*) FROM t_tag_follow WHERE user_id = #{userId}")
    int countByUserId(@Param("userId") Long userId);
}

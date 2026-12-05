package com.stellarloft.content.map;

import com.stellarloft.content.support.InterestRow;
import com.stellarloft.content.support.RecommendationPostRow;
import com.stellarloft.content.support.RecommendationSourceRow;
import com.stellarloft.content.support.RecommendationTagRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 推荐域的只读 Mapper（跨表投影）。
 *
 * <p><b>模块边界例外（见 backend/README 取舍 77–92 与「过渡期共库与只读跨域 Mapper 白名单」）</b>：
 * 推荐需要一次取出候选行、
 * 兴趣聚合与批量标签，走业务 Service 会变成 N+1；与 {@code StatisticsMapper} /
 * {@code SearchMapper} 同口径，直接在只读 Mapper 里写 {@code @Select}，
 * 不注入任何业务 Service。
 *
 * <p>约束：
 * <ul>
 *   <li>只允许 SELECT；任何接口都不写库（推荐流 / 相关推荐都是只读事务）。</li>
 *   <li>原生 SQL 必须显式 {@code deleted = 0}；推荐候选还必须显式
 *       {@code status = 'PUBLISHED'} 与 {@code published_at IS NOT NULL}。</li>
 *   <li>文本块首个非空白字符必须是 {@code <script>}（门禁见 RecommendationMapperSqlTest）；
 *       XML 比较符写成 {@code &lt;&gt;}，全部参数 {@code #{}} 绑定，禁止 {@code ${}}。</li>
 *   <li>候选池的 {@code NOT EXISTS}（排除已点赞 / 已收藏）必须写在 {@code LIMIT} 之前，
 *       先排除再截断。</li>
 * </ul>
 */
@Mapper
public interface RecommendationMapper {

    /**
     * 推荐候选池：hot=false 走「最新 150」，hot=true 走「最热 150」。
     * 排除自己的帖子、拉黑作者、已点赞 / 已收藏的帖子。
     */
    @Select("""
            <script>
            SELECT p.id, p.author_id,
                   u.username AS author_username, u.nickname AS author_nickname,
                   u.avatar_url AS author_avatar_url, u.role AS author_role,
                   p.board_id, b.slug AS board_slug, b.name AS board_name,
                   p.title, p.summary, p.view_count, p.like_count, p.favorite_count, p.comment_count,
                   p.is_pinned, p.is_featured, p.is_locked, p.published_at, p.created_at
            FROM t_post p
            LEFT JOIN t_content_user_projection u ON u.user_id = p.author_id
            LEFT JOIN t_board b ON b.id = p.board_id
            WHERE p.deleted = 0 AND p.status = 'PUBLISHED'
              AND p.published_at IS NOT NULL
              AND NOT EXISTS (SELECT 1 FROM t_content_user_projection au WHERE au.user_id = p.author_id
                  AND (au.deleted = 1 OR au.status IN ('BANNED','DISABLED')))
              AND p.published_at &gt;= #{since}
              AND p.author_id &lt;&gt; #{viewerId}
            <if test="blockedIds != null and blockedIds.size() > 0">
              AND p.author_id NOT IN
              <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                #{blockedId}
              </foreach>
            </if>
              AND NOT EXISTS (SELECT 1 FROM t_post_like l
                              WHERE l.post_id = p.id AND l.user_id = #{viewerId})
              AND NOT EXISTS (SELECT 1 FROM t_post_favorite f
                              WHERE f.post_id = p.id AND f.user_id = #{viewerId})
            <choose>
              <when test="hot">
                ORDER BY p.hot_score DESC, p.published_at DESC, p.id DESC
              </when>
              <otherwise>
                ORDER BY p.published_at DESC, p.id DESC
              </otherwise>
            </choose>
            LIMIT #{limit}
            </script>
            """)
    List<RecommendationPostRow> findFeedCandidates(@Param("viewerId") Long viewerId,
                                                   @Param("since") LocalDateTime since,
                                                   @Param("blockedIds") List<Long> blockedIds,
                                                   @Param("hot") boolean hot,
                                                   @Param("limit") int limit);

    /**
     * 板块兴趣（近 180 天点赞 1 / 收藏 3）。只按「帖子」计一次板块权重，
     * 不 JOIN 标签表——多标签帖不能把同一板块重复计权重（与标签查询分两条 SQL 的原因）。
     */
    @Select("""
            <script>
            SELECT board_id, NULL AS tag_id, SUM(weight) AS weight
            FROM (
                SELECT p.board_id AS board_id, 1 AS weight
                FROM t_post_like l
                JOIN t_post p ON p.id = l.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
                WHERE l.user_id = #{userId} AND l.created_at &gt;= #{since}
                UNION ALL
                SELECT p.board_id AS board_id, 3 AS weight
                FROM t_post_favorite f
                JOIN t_post p ON p.id = f.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
                WHERE f.user_id = #{userId} AND f.created_at &gt;= #{since}
            ) x
            GROUP BY board_id
            ORDER BY weight DESC, board_id ASC
            LIMIT #{limit}
            </script>
            """)
    List<InterestRow> findBoardInterestRows(@Param("userId") Long userId,
                                            @Param("since") LocalDateTime since,
                                            @Param("limit") int limit);

    /**
     * 标签兴趣（近 180 天点赞 1 / 收藏 3）。同一帖子的每个标签都拿完整权重（不按标签数均分）。
     */
    @Select("""
            <script>
            SELECT NULL AS board_id, tag_id, SUM(weight) AS weight
            FROM (
                SELECT pt.tag_id AS tag_id, 1 AS weight
                FROM t_post_like l
                JOIN t_post p ON p.id = l.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
                JOIN t_post_tag pt ON pt.post_id = p.id
                WHERE l.user_id = #{userId} AND l.created_at &gt;= #{since}
                UNION ALL
                SELECT pt.tag_id AS tag_id, 3 AS weight
                FROM t_post_favorite f
                JOIN t_post p ON p.id = f.post_id AND p.deleted = 0 AND p.status = 'PUBLISHED'
                JOIN t_post_tag pt ON pt.post_id = p.id
                WHERE f.user_id = #{userId} AND f.created_at &gt;= #{since}
            ) x
            GROUP BY tag_id
            ORDER BY weight DESC, tag_id ASC
            LIMIT #{limit}
            </script>
            """)
    List<InterestRow> findTagInterestRows(@Param("userId") Long userId,
                                          @Param("since") LocalDateTime since,
                                          @Param("limit") int limit);

    /**
     * 相关推荐候选（同板块 OR 共享标签，近 180 天）。登录态按双向拉黑关系排除作者；
     * 排序与最终截断由 Java 打分决定，SQL 先按时间取 100 条。
     */
    @Select("""
            <script>
            SELECT p.id, p.author_id,
                   u.username AS author_username, u.nickname AS author_nickname,
                   u.avatar_url AS author_avatar_url, u.role AS author_role,
                   p.board_id, b.slug AS board_slug, b.name AS board_name,
                   p.title, p.summary, p.view_count, p.like_count, p.favorite_count, p.comment_count,
                   p.is_pinned, p.is_featured, p.is_locked, p.published_at, p.created_at
            FROM t_post p
            LEFT JOIN t_content_user_projection u ON u.user_id = p.author_id
            LEFT JOIN t_board b ON b.id = p.board_id
            WHERE p.deleted = 0 AND p.status = 'PUBLISHED'
              AND p.published_at IS NOT NULL
              AND NOT EXISTS (SELECT 1 FROM t_content_user_projection au WHERE au.user_id = p.author_id
                  AND (au.deleted = 1 OR au.status IN ('BANNED','DISABLED')))
              AND p.published_at &gt;= #{since}
              AND p.id &lt;&gt; #{postId}
              <if test="blockedIds != null and blockedIds.size() > 0">
                AND p.author_id NOT IN
                <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                  #{blockedId}
                </foreach>
              </if>
              AND (
                p.board_id = #{boardId}
                <if test="tagIds != null and tagIds.size() > 0">
                  OR EXISTS (
                    SELECT 1 FROM t_post_tag pt
                    WHERE pt.post_id = p.id AND pt.tag_id IN
                    <foreach collection="tagIds" item="tagId" open="(" separator="," close=")">
                      #{tagId}
                    </foreach>
                  )
                </if>
              )
            ORDER BY p.published_at DESC, p.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<RecommendationPostRow> findRelatedCandidates(@Param("postId") Long postId,
                                                      @Param("boardId") Long boardId,
                                                      @Param("tagIds") List<Long> tagIds,
                                                      @Param("since") LocalDateTime since,
                                                      @Param("blockedIds") List<Long> blockedIds,
                                                      @Param("limit") int limit);

    /** 相关推荐的源帖（不校验 status：草稿 / 待审 / 驳回 / 隐藏由 Service 统一 404）。 */
    @Select("SELECT id, board_id, status FROM t_post p WHERE id = #{postId} AND deleted = 0 "
            + "AND NOT EXISTS (SELECT 1 FROM t_content_user_projection au WHERE au.user_id = p.author_id "
            + "AND (au.deleted = 1 OR au.status IN ('BANNED','DISABLED')))")
    RecommendationSourceRow findSourcePost(@Param("postId") Long postId);

    /** 源帖的标签 ID 列表。 */
    @Select("SELECT tag_id FROM t_post_tag WHERE post_id = #{postId} ORDER BY id")
    List<Long> findTagIdsByPostId(@Param("postId") Long postId);

    /** 批量取候选帖的标签（只在候选非空时调用；IN 列表 ≤300）。 */
    @Select("""
            <script>
            SELECT pt.post_id, t.id AS tag_id, t.name AS tag_name
            FROM t_post_tag pt
            JOIN t_tag t ON t.id = pt.tag_id
            WHERE pt.post_id IN
            <foreach collection="postIds" item="postId" open="(" separator="," close=")">
              #{postId}
            </foreach>
            ORDER BY pt.id
            </script>
            """)
    List<RecommendationTagRow> findTagsByPostIds(@Param("postIds") List<Long> postIds);
}

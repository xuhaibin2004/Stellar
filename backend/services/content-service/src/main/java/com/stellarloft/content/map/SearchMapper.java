package com.stellarloft.content.map;

import com.stellarloft.content.support.AnswerSearchRow;
import com.stellarloft.content.support.PostSearchRow;
import com.stellarloft.content.support.QuestionSearchRow;
import com.stellarloft.content.support.TagSearchRow;
import com.stellarloft.content.support.TagSuggestRow;
import com.stellarloft.content.support.TitleSuggestRow;
import com.stellarloft.content.support.UserSearchRow;
import com.stellarloft.content.support.UserSuggestRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import com.stellarloft.content.domain.service.SearchQueryNormalizer;

/**
 * 全站搜索的只读 Mapper（跨表投影）。
 *
 * <p><b>模块边界例外（见 backend/README 取舍 61–76 与「过渡期共库与只读跨域 Mapper 白名单」）</b>：
 * 搜索需要一次 JOIN 出作者、板块、
 * 标题与正文，走业务 Service 会变成 N+1 与跨模块 DTO 拼装；因此与 {@code StatisticsMapper}
 * 同口径，直接在只读 Mapper 里写 {@code @Select}，不注入任何业务 Service。
 *
 * <p>约束：
 * <ul>
 *   <li>只允许 SELECT；任何接口都不写库。</li>
 *   <li>原生 SQL 必须显式 {@code deleted = 0}（逻辑删除只对 MyBatis-Plus 的 Wrapper 生效）；
 *       内容表还必须显式 {@code status = 'PUBLISHED'}。</li>
 *   <li>全部参数用 {@code #{}} 绑定，禁止 {@code ${}}；布尔短语与 LIKE 模式由
 *       {@code SearchQueryNormalizer} 生成。</li>
 *   <li>{@code MATCH} 的列清单必须与 V10 的 FULLTEXT 索引完全一致，否则 MySQL 报 1191。</li>
 *   <li>作者 LEFT JOIN 的 {@code u.deleted = 0} 必须放在 ON，不能放 WHERE，
 *       否则已注销作者的内容会整条消失。</li>
 * </ul>
 */
@Mapper
public interface SearchMapper {

    // ---------------------------------------------------------------- 帖子

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_post p
            WHERE p.deleted = 0 AND p.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = p.author_id
                  AND au.status IN ('BANNED','DISABLED'))
            <choose>
              <when test="fulltext">
                AND MATCH(p.title, p.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE)
              </when>
              <otherwise>
                AND
                <foreach collection="patterns" item="pattern" separator=" AND ">
                  (p.title LIKE #{pattern} OR p.content_md LIKE #{pattern})
                </foreach>
              </otherwise>
            </choose>
            </script>
            """)
    int countPosts(@Param("booleanQuery") String booleanQuery,
                   @Param("patterns") List<String> patterns,
                   @Param("fulltext") boolean fulltext);

    @Select("""
            <script>
            SELECT p.id, p.title, p.content_md AS content_excerpt,
                   p.published_at, p.board_id, b.name AS board_name,
                   u.id AS author_id, u.username AS author_username, u.nickname AS author_nickname,
                   u.avatar_url AS author_avatar_url, u.role AS author_role,
                   p.view_count, p.like_count, p.comment_count
                   <if test="fulltext">
                   , MATCH(p.title, p.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE) AS score
                   </if>
            FROM t_post p
            LEFT JOIN t_user u ON u.id = p.author_id AND u.deleted = 0
            LEFT JOIN t_board b ON b.id = p.board_id
            WHERE p.deleted = 0 AND p.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = p.author_id
                  AND au.status IN ('BANNED','DISABLED'))
            <choose>
              <when test="fulltext">
                AND MATCH(p.title, p.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE)
              </when>
              <otherwise>
                AND
                <foreach collection="patterns" item="pattern" separator=" AND ">
                  (p.title LIKE #{pattern} OR p.content_md LIKE #{pattern})
                </foreach>
              </otherwise>
            </choose>
            <choose>
              <when test="latest">ORDER BY p.published_at DESC, p.id DESC</when>
              <when test="fulltext">ORDER BY score DESC, p.published_at DESC, p.id DESC</when>
              <otherwise>ORDER BY p.published_at DESC, p.id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<PostSearchRow> searchPosts(@Param("booleanQuery") String booleanQuery,
                                    @Param("patterns") List<String> patterns,
                                    @Param("fulltext") boolean fulltext,
                                    @Param("latest") boolean latest,
                                    @Param("offset") int offset,
                                    @Param("limit") int limit);

    // ---------------------------------------------------------------- 问题

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_question qn
            WHERE qn.deleted = 0 AND qn.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = qn.author_id
                  AND au.status IN ('BANNED','DISABLED'))
            <choose>
              <when test="fulltext">
                AND MATCH(qn.title, qn.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE)
              </when>
              <otherwise>
                AND
                <foreach collection="patterns" item="pattern" separator=" AND ">
                  (qn.title LIKE #{pattern} OR qn.content_md LIKE #{pattern})
                </foreach>
              </otherwise>
            </choose>
            </script>
            """)
    int countQuestions(@Param("booleanQuery") String booleanQuery,
                       @Param("patterns") List<String> patterns,
                       @Param("fulltext") boolean fulltext);

    @Select("""
            <script>
            SELECT qn.id, qn.title, qn.content_md AS content_excerpt,
                   qn.created_at, qn.board_id, b.name AS board_name,
                   u.id AS author_id, u.username AS author_username, u.nickname AS author_nickname,
                   u.avatar_url AS author_avatar_url, u.role AS author_role,
                   qn.view_count, qn.answer_count, qn.accepted_answer_id
                   <if test="fulltext">
                   , MATCH(qn.title, qn.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE) AS score
                   </if>
            FROM t_question qn
            LEFT JOIN t_user u ON u.id = qn.author_id AND u.deleted = 0
            LEFT JOIN t_board b ON b.id = qn.board_id
            WHERE qn.deleted = 0 AND qn.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = qn.author_id
                  AND au.status IN ('BANNED','DISABLED'))
            <choose>
              <when test="fulltext">
                AND MATCH(qn.title, qn.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE)
              </when>
              <otherwise>
                AND
                <foreach collection="patterns" item="pattern" separator=" AND ">
                  (qn.title LIKE #{pattern} OR qn.content_md LIKE #{pattern})
                </foreach>
              </otherwise>
            </choose>
            <choose>
              <when test="latest">ORDER BY qn.created_at DESC, qn.id DESC</when>
              <when test="fulltext">ORDER BY score DESC, qn.created_at DESC, qn.id DESC</when>
              <otherwise>ORDER BY qn.created_at DESC, qn.id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<QuestionSearchRow> searchQuestions(@Param("booleanQuery") String booleanQuery,
                                            @Param("patterns") List<String> patterns,
                                            @Param("fulltext") boolean fulltext,
                                            @Param("latest") boolean latest,
                                            @Param("offset") int offset,
                                            @Param("limit") int limit);

    // ---------------------------------------------------------------- 回答（必须 JOIN 问题）

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_answer a
            JOIN t_question qn ON qn.id = a.question_id AND qn.deleted = 0 AND qn.status = 'PUBLISHED'
            WHERE a.deleted = 0 AND a.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = a.author_id
                  AND au.status IN ('BANNED','DISABLED'))
              AND NOT EXISTS (SELECT 1 FROM t_user qu WHERE qu.id = qn.author_id
                  AND qu.status IN ('BANNED','DISABLED'))
              <choose>
              <when test="fulltext">
                AND MATCH(a.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE)
              </when>
              <otherwise>
                AND
                <foreach collection="patterns" item="pattern" separator=" AND ">
                  a.content_md LIKE #{pattern}
                </foreach>
              </otherwise>
            </choose>
            </script>
            """)
    int countAnswers(@Param("booleanQuery") String booleanQuery,
                     @Param("patterns") List<String> patterns,
                     @Param("fulltext") boolean fulltext);

    @Select("""
            <script>
            SELECT a.id, a.question_id, qn.title AS question_title,
                   a.content_md AS content_excerpt, a.created_at,
                   u.id AS author_id, u.username AS author_username, u.nickname AS author_nickname,
                   u.avatar_url AS author_avatar_url, u.role AS author_role
                   <if test="fulltext">
                   , MATCH(a.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE) AS score
                   </if>
            FROM t_answer a
            JOIN t_question qn ON qn.id = a.question_id AND qn.deleted = 0 AND qn.status = 'PUBLISHED'
            LEFT JOIN t_user u ON u.id = a.author_id AND u.deleted = 0
            WHERE a.deleted = 0 AND a.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = a.author_id
                  AND au.status IN ('BANNED','DISABLED'))
              AND NOT EXISTS (SELECT 1 FROM t_user qu WHERE qu.id = qn.author_id
                  AND qu.status IN ('BANNED','DISABLED'))
              <choose>
              <when test="fulltext">
                AND MATCH(a.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE)
              </when>
              <otherwise>
                AND
                <foreach collection="patterns" item="pattern" separator=" AND ">
                  a.content_md LIKE #{pattern}
                </foreach>
              </otherwise>
            </choose>
            <choose>
              <when test="latest">ORDER BY a.created_at DESC, a.id DESC</when>
              <when test="fulltext">ORDER BY score DESC, a.created_at DESC, a.id DESC</when>
              <otherwise>ORDER BY a.created_at DESC, a.id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<AnswerSearchRow> searchAnswers(@Param("booleanQuery") String booleanQuery,
                                        @Param("patterns") List<String> patterns,
                                        @Param("fulltext") boolean fulltext,
                                        @Param("latest") boolean latest,
                                        @Param("offset") int offset,
                                        @Param("limit") int limit);

    // ---------------------------------------------------------------- 用户

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_user
            WHERE deleted = 0 AND status = 'ACTIVE'
              AND
              <foreach collection="patterns" item="pattern" separator=" AND ">
                (username LIKE #{pattern} OR nickname LIKE #{pattern})
              </foreach>
            </script>
            """)
    int countUsers(@Param("patterns") List<String> patterns);

    @Select("""
            <script>
            SELECT id, username, nickname, avatar_url, role, bio, created_at
            FROM t_user
            WHERE deleted = 0 AND status = 'ACTIVE'
              AND
              <foreach collection="patterns" item="pattern" separator=" AND ">
                (username LIKE #{pattern} OR nickname LIKE #{pattern})
              </foreach>
            <choose>
              <when test="latest">ORDER BY created_at DESC, id DESC</when>
              <otherwise>ORDER BY (username = #{q}) DESC, (username LIKE #{prefix}) DESC, reputation DESC, id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<UserSearchRow> searchUsers(@Param("q") String q,
                                    @Param("prefix") String prefix,
                                    @Param("patterns") List<String> patterns,
                                    @Param("latest") boolean latest,
                                    @Param("offset") int offset,
                                    @Param("limit") int limit);

    // ---------------------------------------------------------------- 标签（t_tag 没有 deleted 列）

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_tag
            WHERE
            <foreach collection="patterns" item="pattern" separator=" AND ">
              name LIKE #{pattern}
            </foreach>
            </script>
            """)
    int countTags(@Param("patterns") List<String> patterns);

    @Select("""
            <script>
            SELECT id, name, post_count, question_count, created_at
            FROM t_tag
            WHERE
            <foreach collection="patterns" item="pattern" separator=" AND ">
              name LIKE #{pattern}
            </foreach>
            <choose>
              <when test="latest">ORDER BY created_at DESC, id DESC</when>
              <otherwise>ORDER BY (name = #{q}) DESC, (name LIKE #{prefix}) DESC, (post_count + question_count) DESC, id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<TagSearchRow> searchTags(@Param("q") String q,
                                  @Param("prefix") String prefix,
                                  @Param("patterns") List<String> patterns,
                                  @Param("latest") boolean latest,
                                  @Param("offset") int offset,
                                  @Param("limit") int limit);

    // ---------------------------------------------------------------- 联想

    @Select("""
            <script>
            SELECT id, name, post_count, question_count
            FROM t_tag
            WHERE name LIKE #{pattern}
            ORDER BY (name = #{q}) DESC, (name LIKE #{prefix}) DESC, (post_count + question_count) DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<TagSuggestRow> suggestTags(@Param("q") String q,
                                    @Param("prefix") String prefix,
                                    @Param("pattern") String pattern,
                                    @Param("limit") int limit);

    @Select("""
            <script>
            SELECT id, username, nickname, avatar_url, role
            FROM t_user
            WHERE deleted = 0 AND status = 'ACTIVE'
              AND (username LIKE #{pattern} OR nickname LIKE #{pattern})
            ORDER BY (username = #{q}) DESC, (username LIKE #{prefix}) DESC, reputation DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<UserSuggestRow> suggestUsers(@Param("q") String q,
                                      @Param("prefix") String prefix,
                                      @Param("pattern") String pattern,
                                      @Param("limit") int limit);

    @Select("""
            <script>
            SELECT id, title
            FROM t_post p
            WHERE p.deleted = 0 AND p.status = 'PUBLISHED' AND p.title LIKE #{pattern}
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = p.author_id
                  AND au.status IN ('BANNED','DISABLED'))
            ORDER BY (title = #{q}) DESC, published_at DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<TitleSuggestRow> suggestPostTitles(@Param("q") String q,
                                            @Param("prefix") String prefix,
                                            @Param("pattern") String pattern,
                                            @Param("limit") int limit);

    @Select("""
            <script>
            SELECT id, title
            FROM t_question qn
            WHERE qn.deleted = 0 AND qn.status = 'PUBLISHED' AND qn.title LIKE #{pattern}
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = qn.author_id
                  AND au.status IN ('BANNED','DISABLED'))
            ORDER BY (title = #{q}) DESC, created_at DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<TitleSuggestRow> suggestQuestionTitles(@Param("q") String q,
                                                @Param("prefix") String prefix,
                                                @Param("pattern") String pattern,
                                                @Param("limit") int limit);
}

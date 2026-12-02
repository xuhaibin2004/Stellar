package com.stellarloft.content.map;

import com.stellarloft.content.support.AnswerSearchRow;
import com.stellarloft.content.support.PostSearchRow;
import com.stellarloft.content.support.QuestionSearchRow;
import com.stellarloft.content.support.SearchFilter;
import com.stellarloft.content.support.SearchTagRow;
import com.stellarloft.content.support.TagRow;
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
 *   <li>内容过滤条件由 {@link SearchFilter}（{@code @Param("f")}）驱动，逐条件 {@code <if>} 渲染；
 *       排序走 {@code sort} 线上值白名单 {@code <choose>}，禁止拼接列名；搜索排序不带 is_pinned。</li>
 *   <li>标签页签与联想只取启用标签（{@code t.is_active = 1}），并支持别名命中：
 *       名称命中或任一别名命中都返回<b>规范标签</b>，别名文本由 {@code alias} 列带出。</li>
 * </ul>
 */
@Mapper
public interface SearchMapper {

    // ------------------------------------------------ 内容过滤片段（4.2 适用矩阵；编译期常量拼进 @Select）

    /**
     * 帖子过滤：板块 / 作者 / 标签 EXISTS / 发布时间自然日闭开区间。
     * 每个条件独立 {@code <if>}：{@code f} 为 none() 时全部不渲染（向后兼容，SQL 与未过滤逐字一致）。
     */
    String POST_FILTERS = """
              <if test="f.boardId != null"> AND p.board_id = #{f.boardId}</if>
              <if test="f.authorId != null"> AND p.author_id = #{f.authorId}</if>
              <if test="f.tagId != null">
                AND EXISTS (SELECT 1 FROM t_post_tag fpt WHERE fpt.post_id = p.id AND fpt.tag_id = #{f.tagId})
              </if>
              <if test="f.fromInclusive != null"> AND p.published_at &gt;= #{f.fromInclusive}</if>
              <if test="f.toExclusive != null"> AND p.published_at &lt; #{f.toExclusive}</if>
            """;

    /** 问题过滤：solved 用 accepted_answer_id 判定（已解决 = 已采纳回答存在） */
    String QUESTION_FILTERS = """
              <if test="f.boardId != null"> AND qn.board_id = #{f.boardId}</if>
              <if test="f.authorId != null"> AND qn.author_id = #{f.authorId}</if>
              <if test="f.tagId != null">
                AND EXISTS (SELECT 1 FROM t_question_tag fqt WHERE fqt.question_id = qn.id AND fqt.tag_id = #{f.tagId})
              </if>
              <if test="f.fromInclusive != null"> AND qn.created_at &gt;= #{f.fromInclusive}</if>
              <if test="f.toExclusive != null"> AND qn.created_at &lt; #{f.toExclusive}</if>
              <if test="f.solved != null">
                <choose>
                  <when test="f.solved"> AND qn.accepted_answer_id IS NOT NULL</when>
                  <otherwise> AND qn.accepted_answer_id IS NULL</otherwise>
                </choose>
              </if>
            """;

    /** 回答过滤：板块与 solved 取自所属问题（查询已 INNER JOIN t_question qn），作者与时间用回答自身字段 */
    String ANSWER_FILTERS = """
              <if test="f.boardId != null"> AND qn.board_id = #{f.boardId}</if>
              <if test="f.authorId != null"> AND a.author_id = #{f.authorId}</if>
              <if test="f.tagId != null">
                AND EXISTS (SELECT 1 FROM t_question_tag fqt WHERE fqt.question_id = a.question_id AND fqt.tag_id = #{f.tagId})
              </if>
              <if test="f.fromInclusive != null"> AND a.created_at &gt;= #{f.fromInclusive}</if>
              <if test="f.toExclusive != null"> AND a.created_at &lt; #{f.toExclusive}</if>
              <if test="f.solved != null">
                <choose>
                  <when test="f.solved"> AND qn.accepted_answer_id IS NOT NULL</when>
                  <otherwise> AND qn.accepted_answer_id IS NULL</otherwise>
                </choose>
              </if>
            """;

    // ---------------------------------------------------------------- 文本匹配片段（设计文档 6.2）

    /**
     * 帖子文本条件 + 标签命中，<b>调用方必须整体包在一对括号里</b>：{@code AND ( 本片段 )}。
     *
     * <p>这是本模块风险最高的点：如果不加外层括号就直接追加 {@code OR EXISTS}，{@code OR} 会越过
     * {@code deleted = 0} / {@code status = 'PUBLISHED'} / 封禁作者 / 拉黑作者四道门，
     * 导致草稿、隐藏内容与被拉黑作者的内容泄漏。{@code SearchServiceImplTest} 里有对应的
     * SQL 文本断言守着这条红线。
     *
     * <p>{@code matchedTagId} 为空时不渲染标签分支，片段退化为改造前的纯文本条件。
     */
    String POST_TEXT_MATCH = """
      <choose>
        <when test="fulltext">MATCH(p.title, p.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE)</when>
        <otherwise>
          <foreach collection="patterns" item="pattern" separator=" AND ">
            (p.title LIKE #{pattern} OR p.content_md LIKE #{pattern})
          </foreach>
        </otherwise>
      </choose>
      <if test="matchedTagId != null">
        OR EXISTS (SELECT 1 FROM t_post_tag mpt WHERE mpt.post_id = p.id AND mpt.tag_id = #{matchedTagId})
      </if>
    """;

    /** 问题版文本条件 + 标签命中；括号约定同 {@link #POST_TEXT_MATCH} */
    String QUESTION_TEXT_MATCH = """
      <choose>
        <when test="fulltext">MATCH(qn.title, qn.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE)</when>
        <otherwise>
          <foreach collection="patterns" item="pattern" separator=" AND ">
            (qn.title LIKE #{pattern} OR qn.content_md LIKE #{pattern})
          </foreach>
        </otherwise>
      </choose>
      <if test="matchedTagId != null">
        OR EXISTS (SELECT 1 FROM t_question_tag mqt WHERE mqt.question_id = qn.id AND mqt.tag_id = #{matchedTagId})
      </if>
    """;

    // ---------------------------------------------------------------- 帖子

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_post p
            WHERE p.deleted = 0 AND p.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = p.author_id
                  AND au.status IN ('BANNED','DISABLED'))
              <if test="blockedIds != null and blockedIds.size() > 0">
                AND p.author_id NOT IN
                <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                  #{blockedId}
                </foreach>
              </if>
            """ + POST_FILTERS + """
            AND (
            """ + POST_TEXT_MATCH + """
            )
            </script>
            """)
    int countPosts(@Param("booleanQuery") String booleanQuery,
                   @Param("patterns") List<String> patterns,
                   @Param("fulltext") boolean fulltext,
                   @Param("blockedIds") List<Long> blockedIds,
                   @Param("f") SearchFilter f,
                   @Param("matchedTagId") Long matchedTagId);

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
                   <if test="matchedTagId != null">
                   , EXISTS (SELECT 1 FROM t_post_tag th WHERE th.post_id = p.id AND th.tag_id = #{matchedTagId}) AS tag_hit
                   </if>
            FROM t_post p
            LEFT JOIN t_user u ON u.id = p.author_id AND u.deleted = 0
            LEFT JOIN t_board b ON b.id = p.board_id
            WHERE p.deleted = 0 AND p.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = p.author_id
                  AND au.status IN ('BANNED','DISABLED'))
              <if test="blockedIds != null and blockedIds.size() > 0">
                AND p.author_id NOT IN
                <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                  #{blockedId}
                </foreach>
              </if>
            """ + POST_FILTERS + """
            AND (
            """ + POST_TEXT_MATCH + """
            )
            <choose>
              <when test="sort == 'hot'">ORDER BY p.hot_score DESC, p.published_at DESC, p.id DESC</when>
              <when test="sort == 'likes'">ORDER BY p.like_count DESC, p.published_at DESC, p.id DESC</when>
              <when test="sort == 'latest'">ORDER BY p.published_at DESC, p.id DESC</when>
              <when test="fulltext and matchedTagId != null">ORDER BY tag_hit DESC, score DESC, p.published_at DESC, p.id DESC</when>
              <when test="fulltext">ORDER BY score DESC, p.published_at DESC, p.id DESC</when>
              <when test="matchedTagId != null">ORDER BY tag_hit DESC, p.published_at DESC, p.id DESC</when>
              <otherwise>ORDER BY p.published_at DESC, p.id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<PostSearchRow> searchPosts(@Param("booleanQuery") String booleanQuery,
                                    @Param("patterns") List<String> patterns,
                                    @Param("fulltext") boolean fulltext,
                                    @Param("sort") String sort,
                                    @Param("offset") int offset,
                                    @Param("limit") int limit,
                                    @Param("blockedIds") List<Long> blockedIds,
                                    @Param("f") SearchFilter f,
                                    @Param("matchedTagId") Long matchedTagId);

    // ---------------------------------------------------------------- 问题

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_question qn
            WHERE qn.deleted = 0 AND qn.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = qn.author_id
                  AND au.status IN ('BANNED','DISABLED'))
              <if test="blockedIds != null and blockedIds.size() > 0">
                AND qn.author_id NOT IN
                <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                  #{blockedId}
                </foreach>
              </if>
            """ + QUESTION_FILTERS + """
            AND (
            """ + QUESTION_TEXT_MATCH + """
            )
            </script>
            """)
    int countQuestions(@Param("booleanQuery") String booleanQuery,
                       @Param("patterns") List<String> patterns,
                       @Param("fulltext") boolean fulltext,
                       @Param("blockedIds") List<Long> blockedIds,
                       @Param("f") SearchFilter f,
                       @Param("matchedTagId") Long matchedTagId);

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
                   <if test="matchedTagId != null">
                   , EXISTS (SELECT 1 FROM t_question_tag th WHERE th.question_id = qn.id AND th.tag_id = #{matchedTagId}) AS tag_hit
                   </if>
            FROM t_question qn
            LEFT JOIN t_user u ON u.id = qn.author_id AND u.deleted = 0
            LEFT JOIN t_board b ON b.id = qn.board_id
            WHERE qn.deleted = 0 AND qn.status = 'PUBLISHED'
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = qn.author_id
                  AND au.status IN ('BANNED','DISABLED'))
              <if test="blockedIds != null and blockedIds.size() > 0">
                AND qn.author_id NOT IN
                <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                  #{blockedId}
                </foreach>
              </if>
            """ + QUESTION_FILTERS + """
            AND (
            """ + QUESTION_TEXT_MATCH + """
            )
            <choose>
              <when test="sort == 'hot'">ORDER BY qn.hot_score DESC, qn.created_at DESC, qn.id DESC</when>
              <when test="sort == 'latest'">ORDER BY qn.created_at DESC, qn.id DESC</when>
              <when test="fulltext and matchedTagId != null">ORDER BY tag_hit DESC, score DESC, qn.created_at DESC, qn.id DESC</when>
              <when test="fulltext">ORDER BY score DESC, qn.created_at DESC, qn.id DESC</when>
              <when test="matchedTagId != null">ORDER BY tag_hit DESC, qn.created_at DESC, qn.id DESC</when>
              <otherwise>ORDER BY qn.created_at DESC, qn.id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<QuestionSearchRow> searchQuestions(@Param("booleanQuery") String booleanQuery,
                                            @Param("patterns") List<String> patterns,
                                            @Param("fulltext") boolean fulltext,
                                            @Param("sort") String sort,
                                            @Param("offset") int offset,
                                            @Param("limit") int limit,
                                            @Param("blockedIds") List<Long> blockedIds,
                                            @Param("f") SearchFilter f,
                                            @Param("matchedTagId") Long matchedTagId);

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
              <if test="blockedIds != null and blockedIds.size() > 0">
                AND a.author_id NOT IN
                <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                  #{blockedId}
                </foreach>
                AND qn.author_id NOT IN
                <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                  #{blockedId}
                </foreach>
              </if>
              """ + ANSWER_FILTERS + """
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
                     @Param("fulltext") boolean fulltext,
                     @Param("blockedIds") List<Long> blockedIds,
                     @Param("f") SearchFilter f);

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
              <if test="blockedIds != null and blockedIds.size() > 0">
                AND a.author_id NOT IN
                <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                  #{blockedId}
                </foreach>
                AND qn.author_id NOT IN
                <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                  #{blockedId}
                </foreach>
              </if>
              """ + ANSWER_FILTERS + """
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
              <when test="sort == 'hot'">ORDER BY a.is_accepted DESC, (a.upvote_count - a.downvote_count) DESC, a.created_at DESC, a.id DESC</when>
              <when test="sort == 'likes'">ORDER BY a.upvote_count DESC, a.created_at DESC, a.id DESC</when>
              <when test="sort == 'latest'">ORDER BY a.created_at DESC, a.id DESC</when>
              <when test="fulltext">ORDER BY score DESC, a.created_at DESC, a.id DESC</when>
              <otherwise>ORDER BY a.created_at DESC, a.id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<AnswerSearchRow> searchAnswers(@Param("booleanQuery") String booleanQuery,
                                        @Param("patterns") List<String> patterns,
                                        @Param("fulltext") boolean fulltext,
                                        @Param("sort") String sort,
                                        @Param("offset") int offset,
                                        @Param("limit") int limit,
                                        @Param("blockedIds") List<Long> blockedIds,
                                        @Param("f") SearchFilter f);

    // ---------------------------------------------------------------- 标签命中（设计文档 6.1 / 6.4）

    /**
     * 把整个规范化查询词当作候选标签名做<b>精确</b>匹配（大小写不敏感由库排序规则保证）：
     * 命中标签名或任一别名都返回<b>规范标签 ID</b>；停用标签不参与（{@code is_active = 1}）。
     *
     * <p>返回 {@code List} 而不是 {@code Long}：I1（标签名与别名互斥）保证最多 1 条，
     * 但万一出现数据漂移，取首条也不会抛 {@code TooManyResultsException} 让整次搜索失败。
     * {@code UNION}（非 {@code UNION ALL}）自带去重。
     */
    @Select("""
            SELECT t.id FROM t_tag t WHERE t.name = #{q} AND t.is_active = 1
            UNION
            SELECT a.tag_id FROM t_tag_alias a JOIN t_tag t ON t.id = a.tag_id AND t.is_active = 1
            WHERE a.alias = #{q}
            """)
    List<Long> selectActiveTagIdsByExactMatch(@Param("q") String q);

    /**
     * 一页帖子各自的标签摘要（设计文档 6.4）：每页只查一次，禁止 N+1。
     * 不按启停过滤——内容是真实关联了该标签，按 5.7 口径照常展示。
     */
    @Select("""
            <script>
            SELECT pt.post_id AS content_id, t.id AS tag_id, t.name AS tag_name
            FROM t_post_tag pt
            JOIN t_tag t ON t.id = pt.tag_id
            WHERE pt.post_id IN
            <foreach collection="postIds" item="postId" open="(" separator="," close=")">#{postId}</foreach>
            ORDER BY pt.post_id ASC, t.id ASC
            </script>
            """)
    List<SearchTagRow> selectTagsByPostIds(@Param("postIds") List<Long> postIds);

    /** 一页问题各自的标签摘要；列与 {@link #selectTagsByPostIds} 逐字一致，只是关联表不同 */
    @Select("""
            <script>
            SELECT qt.question_id AS content_id, t.id AS tag_id, t.name AS tag_name
            FROM t_question_tag qt
            JOIN t_tag t ON t.id = qt.tag_id
            WHERE qt.question_id IN
            <foreach collection="questionIds" item="questionId" open="(" separator="," close=")">#{questionId}</foreach>
            ORDER BY qt.question_id ASC, t.id ASC
            </script>
            """)
    List<SearchTagRow> selectTagsByQuestionIds(@Param("questionIds") List<Long> questionIds);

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
            <if test="blockedIds != null and blockedIds.size() > 0">
              AND id NOT IN
              <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                #{blockedId}
              </foreach>
            </if>
            </script>
            """)
    int countUsers(@Param("patterns") List<String> patterns,
                   @Param("blockedIds") List<Long> blockedIds);

    @Select("""
            <script>
            SELECT id, username, nickname, avatar_url, role, bio, created_at
            FROM t_user
            WHERE deleted = 0 AND status = 'ACTIVE'
              AND
              <foreach collection="patterns" item="pattern" separator=" AND ">
                (username LIKE #{pattern} OR nickname LIKE #{pattern})
              </foreach>
            <if test="blockedIds != null and blockedIds.size() > 0">
              AND id NOT IN
              <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                #{blockedId}
              </foreach>
            </if>
            <choose>
              <when test="sort == 'hot'">ORDER BY reputation DESC, id DESC</when>
              <when test="sort == 'latest'">ORDER BY created_at DESC, id DESC</when>
              <otherwise>ORDER BY (username = #{q}) DESC, (username LIKE #{prefix}) DESC, reputation DESC, id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<UserSearchRow> searchUsers(@Param("q") String q,
                                    @Param("prefix") String prefix,
                                    @Param("patterns") List<String> patterns,
                                    @Param("sort") String sort,
                                    @Param("offset") int offset,
                                    @Param("limit") int limit,
                                    @Param("blockedIds") List<Long> blockedIds);

    // ---------------------------------------------------------------- 标签（t_tag 没有 deleted 列，有 is_active）

    /**
     * 标签页签计数：只统计<b>启用</b>标签（停用标签不出现在页签，设计文档 5.7）。
     *
     * <p><b>多词语义是「逐词 AND、词内 name/alias 为 OR」</b>：每个查询词都必须命中该标签的名称
     * <b>或</b>它的某个别名，任一词落空即整条排除。
     *
     * <p><b>{@code OR EXISTS} 必须写在 {@code <foreach>} 内部。</b>{@code <foreach>} 只把 item
     * 绑定成内部别名（{@code __frch_pattern_N}），循环外的 {@code #{pattern}} 根本没有对应的参数，
     * MyBatis 会直接抛 {@code BindingException: Parameter 'pattern' not found}——页签与计数是 500，
     * 不是「结果不准」。即使补上参数绑定，循环外的语义也只是
     * {@code (name LIKE 每个词) OR (别名 LIKE 最后一个词)}，既漏掉「词 1 命中名称、词 2 命中别名」的标签，
     * 又让 {@code OR} 越过词间的 {@code AND}。{@code SearchMapperFilterSqlTest} 用 H2 实测守这条。
     *
     * <p>别名用 {@code EXISTS} 而不是 JOIN：名称与别名同时命中时仍只算 1 行，计数与列表口径一致。
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM t_tag t
            WHERE t.is_active = 1
              AND (
                <foreach collection="patterns" item="pattern" separator=" AND ">
                  (t.name LIKE #{pattern}
                   OR EXISTS (SELECT 1 FROM t_tag_alias a WHERE a.tag_id = t.id AND a.alias LIKE #{pattern}))
                </foreach>
              )
            </script>
            """)
    int countTags(@Param("patterns") List<String> patterns);

    /**
     * 标签页签列表：过滤语义与 {@link #countTags} 逐字一致（逐词 AND、词内 name/alias 为 OR）。
     *
     * <p>{@code alias} 列带出「命中任一查询词的别名里 id 最小者」，供副标题展示「别名：xxx」；
     * 名称命中且没有任何别名命中时为 {@code null}（{@link TagRow#getAlias()}）。
     */
    @Select("""
            <script>
            SELECT t.id, t.name, t.post_count, t.question_count, t.created_at,
                   (SELECT a.alias FROM t_tag_alias a
                    WHERE a.tag_id = t.id
                      AND (<foreach collection="patterns" item="aliasPattern" separator=" OR ">
                             a.alias LIKE #{aliasPattern}
                           </foreach>)
                    ORDER BY a.id ASC LIMIT 1) AS alias
            FROM t_tag t
            WHERE t.is_active = 1
              AND (
                <foreach collection="patterns" item="pattern" separator=" AND ">
                  (t.name LIKE #{pattern}
                   OR EXISTS (SELECT 1 FROM t_tag_alias a WHERE a.tag_id = t.id AND a.alias LIKE #{pattern}))
                </foreach>
              )
            <choose>
              <when test="sort == 'hot'">ORDER BY (t.post_count + t.question_count) DESC, t.id DESC</when>
              <when test="sort == 'latest'">ORDER BY t.created_at DESC, t.id DESC</when>
              <otherwise>ORDER BY (t.name = #{q}) DESC, (t.name LIKE #{prefix}) DESC, (t.post_count + t.question_count) DESC, t.id DESC</otherwise>
            </choose>
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<TagRow> searchTags(@Param("q") String q,
                            @Param("prefix") String prefix,
                            @Param("patterns") List<String> patterns,
                            @Param("sort") String sort,
                            @Param("offset") int offset,
                            @Param("limit") int limit);

    // ---------------------------------------------------------------- 联想

    /**
     * 标签联想：只取<b>启用</b>标签（停用标签不出现在联想里）；命中别名时返回规范标签，
     * {@code alias} 列带出命中的别名文本，供副标题展示「别名：xxx」。
     *
     * <p><b>与页签 {@link #countTags} 的口径差异（刻意保留，不是缺陷）</b>：联想只接收<b>一个</b>
     * {@code pattern}，它由 {@code SearchQueryNormalizer.containsPattern(joined(terms))} 生成，
     * 也就是「整串短语」——多词输入 {@code Kotlin 协程} 要求名称或别名连续包含该短语。
     * 页签则按词拆开做逐词 AND。联想是「边打边猜」的补全场景，整串匹配更贴近用户意图，
     * 改成逐词会把大量不相关标签塞进下拉框。{@code SearchMapperFilterSqlTest} 里有用例固化这条差异。
     */
    @Select("""
            <script>
            SELECT t.id, t.name, t.post_count, t.question_count,
                   (SELECT a.alias FROM t_tag_alias a
                    WHERE a.tag_id = t.id AND a.alias LIKE #{pattern}
                    ORDER BY a.id ASC LIMIT 1) AS alias
            FROM t_tag t
            WHERE t.is_active = 1
              AND (t.name LIKE #{pattern}
                   OR EXISTS (SELECT 1 FROM t_tag_alias a WHERE a.tag_id = t.id AND a.alias LIKE #{pattern}))
            ORDER BY (t.name = #{q}) DESC, (t.name LIKE #{prefix}) DESC, (t.post_count + t.question_count) DESC, t.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<TagRow> suggestTags(@Param("q") String q,
                             @Param("prefix") String prefix,
                             @Param("pattern") String pattern,
                             @Param("limit") int limit);

    @Select("""
            <script>
            SELECT id, username, nickname, avatar_url, role
            FROM t_user
            WHERE deleted = 0 AND status = 'ACTIVE'
              AND (username LIKE #{pattern} OR nickname LIKE #{pattern})
            <if test="blockedIds != null and blockedIds.size() > 0">
              AND id NOT IN
              <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                #{blockedId}
              </foreach>
            </if>
            ORDER BY (username = #{q}) DESC, (username LIKE #{prefix}) DESC, reputation DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<UserSuggestRow> suggestUsers(@Param("q") String q,
                                      @Param("prefix") String prefix,
                                      @Param("pattern") String pattern,
                                      @Param("limit") int limit,
                                      @Param("blockedIds") List<Long> blockedIds);

    @Select("""
            <script>
            SELECT id, title
            FROM t_post p
            WHERE p.deleted = 0 AND p.status = 'PUBLISHED' AND p.title LIKE #{pattern}
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = p.author_id
                  AND au.status IN ('BANNED','DISABLED'))
            <if test="blockedIds != null and blockedIds.size() > 0">
              AND p.author_id NOT IN
              <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                #{blockedId}
              </foreach>
            </if>
            ORDER BY (title = #{q}) DESC, published_at DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<TitleSuggestRow> suggestPostTitles(@Param("q") String q,
                                            @Param("prefix") String prefix,
                                            @Param("pattern") String pattern,
                                            @Param("limit") int limit,
                                            @Param("blockedIds") List<Long> blockedIds);

    @Select("""
            <script>
            SELECT id, title
            FROM t_question qn
            WHERE qn.deleted = 0 AND qn.status = 'PUBLISHED' AND qn.title LIKE #{pattern}
              AND NOT EXISTS (SELECT 1 FROM t_user au WHERE au.id = qn.author_id
                  AND au.status IN ('BANNED','DISABLED'))
            <if test="blockedIds != null and blockedIds.size() > 0">
              AND qn.author_id NOT IN
              <foreach collection="blockedIds" item="blockedId" open="(" separator="," close=")">
                #{blockedId}
              </foreach>
            </if>
            ORDER BY (title = #{q}) DESC, created_at DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<TitleSuggestRow> suggestQuestionTitles(@Param("q") String q,
                                                @Param("prefix") String prefix,
                                                @Param("pattern") String pattern,
                                                @Param("limit") int limit,
                                                @Param("blockedIds") List<Long> blockedIds);
}

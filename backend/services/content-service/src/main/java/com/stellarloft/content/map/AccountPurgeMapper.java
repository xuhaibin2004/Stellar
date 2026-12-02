package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 账号注销清理专用 Mapper。
 *
 * <p>所有批量语句都要求调用方传入非空 ID 列表并按 500 分片；SQL 直接操作 deleted 列，
 * 不走 MyBatis-Plus 逻辑删除自动改写。
 */
@Mapper
public interface AccountPurgeMapper {

    // ===== 待删除内容 ID =====

    @Select("SELECT id FROM t_post WHERE author_id = #{userId} AND deleted = 0 ORDER BY id")
    List<Long> selectPostIdsByAuthor(@Param("userId") Long userId);

    @Select("SELECT id FROM t_question WHERE author_id = #{userId} AND deleted = 0 ORDER BY id")
    List<Long> selectQuestionIdsByAuthor(@Param("userId") Long userId);

    @Select("SELECT id FROM t_answer WHERE author_id = #{userId} AND deleted = 0 ORDER BY id")
    List<Long> selectAnswerIdsByAuthor(@Param("userId") Long userId);

    @Select("""
            WITH RECURSIVE tree(id) AS (
                SELECT id FROM t_comment WHERE author_id = #{userId} AND deleted = 0
                UNION
                SELECT c.id FROM t_comment c JOIN tree t ON c.parent_id = t.id WHERE c.deleted = 0
            )
            SELECT id FROM tree ORDER BY id
            """)
    List<Long> selectPostCommentTreeByAuthor(@Param("userId") Long userId);

    @Select("""
            WITH RECURSIVE tree(id) AS (
                SELECT id FROM t_answer_comment WHERE author_id = #{userId} AND deleted = 0
                UNION
                SELECT c.id FROM t_answer_comment c JOIN tree t ON c.parent_id = t.id WHERE c.deleted = 0
            )
            SELECT id FROM tree ORDER BY id
            """)
    List<Long> selectAnswerCommentTreeByAuthor(@Param("userId") Long userId);

    @Select("""
            WITH RECURSIVE tree(id) AS (
                SELECT id FROM t_question_comment WHERE author_id = #{userId} AND deleted = 0
                UNION
                SELECT c.id FROM t_question_comment c JOIN tree t ON c.parent_id = t.id WHERE c.deleted = 0
            )
            SELECT id FROM tree ORDER BY id
            """)
    List<Long> selectQuestionCommentTreeByAuthor(@Param("userId") Long userId);

    @Select("""
            <script>
            SELECT id FROM t_comment WHERE deleted = 0 AND post_id IN
            <foreach collection="postIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY id
            </script>
            """)
    List<Long> selectPostCommentIdsByPostIds(@Param("postIds") List<Long> postIds);

    @Select("""
            <script>
            SELECT id FROM t_answer_comment WHERE deleted = 0 AND answer_id IN
            <foreach collection="answerIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY id
            </script>
            """)
    List<Long> selectAnswerCommentIdsByAnswerIds(@Param("answerIds") List<Long> answerIds);

    @Select("""
            <script>
            SELECT id FROM t_question_comment WHERE deleted = 0 AND question_id IN
            <foreach collection="questionIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY id
            </script>
            """)
    List<Long> selectQuestionCommentIdsByQuestionIds(@Param("questionIds") List<Long> questionIds);

    @Select("""
            <script>
            SELECT id FROM t_answer WHERE deleted = 0 AND question_id IN
            <foreach collection="questionIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY id
            </script>
            """)
    List<Long> selectAnswerIdsByQuestionIds(@Param("questionIds") List<Long> questionIds);

    // ===== 受影响父行（计数重算范围） =====

    @Select("""
            SELECT DISTINCT id FROM (
                SELECT id FROM t_post WHERE author_id = #{userId}
                UNION ALL SELECT post_id FROM t_post_like WHERE user_id = #{userId}
                UNION ALL SELECT post_id FROM t_post_favorite WHERE user_id = #{userId}
                UNION ALL SELECT post_id FROM t_comment WHERE author_id = #{userId}
            ) x ORDER BY id
            """)
    List<Long> selectAffectedPostIds(@Param("userId") Long userId);

    @Select("""
            SELECT DISTINCT id FROM (
                SELECT id FROM t_question WHERE author_id = #{userId}
                UNION ALL SELECT question_id FROM t_answer WHERE author_id = #{userId}
                UNION ALL SELECT question_id FROM t_question_comment WHERE author_id = #{userId}
                UNION ALL SELECT q.id FROM t_question q JOIN t_answer a ON a.id = q.accepted_answer_id
                           WHERE a.author_id = #{userId}
            ) x ORDER BY id
            """)
    List<Long> selectAffectedQuestionIds(@Param("userId") Long userId);

    @Select("""
            SELECT DISTINCT id FROM (
                SELECT id FROM t_answer WHERE author_id = #{userId}
                UNION ALL SELECT answer_id FROM t_answer_vote WHERE user_id = #{userId}
                UNION ALL SELECT answer_id FROM t_answer_comment WHERE author_id = #{userId}
            ) x ORDER BY id
            """)
    List<Long> selectAffectedAnswerIds(@Param("userId") Long userId);

    @Select("""
            <script>
            SELECT DISTINCT board_id FROM t_post WHERE id IN
            <foreach collection="postIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> selectBoardIdsByPostIds(@Param("postIds") List<Long> postIds);

    @Select("""
            <script>
            SELECT DISTINCT board_id FROM t_question WHERE id IN
            <foreach collection="questionIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> selectBoardIdsByQuestionIds(@Param("questionIds") List<Long> questionIds);

    @Select("""
            <script>
            SELECT DISTINCT tag_id FROM t_post_tag WHERE post_id IN
            <foreach collection="postIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> selectTagIdsByPostIds(@Param("postIds") List<Long> postIds);

    @Select("""
            <script>
            SELECT DISTINCT tag_id FROM t_question_tag WHERE question_id IN
            <foreach collection="questionIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> selectTagIdsByQuestionIds(@Param("questionIds") List<Long> questionIds);

    // ===== 跨域修正采集 =====

    @Select("""
            SELECT pl.post_id, p.author_id, COUNT(*) AS cnt
            FROM t_post_like pl JOIN t_post p ON p.id = pl.post_id
            WHERE pl.user_id = #{userId}
            GROUP BY pl.post_id, p.author_id
            ORDER BY pl.post_id
            """)
    List<PostInteractionRow> selectLikesByUser(@Param("userId") Long userId);

    @Select("""
            SELECT pf.post_id, p.author_id, COUNT(*) AS cnt
            FROM t_post_favorite pf JOIN t_post p ON p.id = pf.post_id
            WHERE pf.user_id = #{userId}
            GROUP BY pf.post_id, p.author_id
            ORDER BY pf.post_id
            """)
    List<PostInteractionRow> selectFavoritesByUser(@Param("userId") Long userId);

    @Select("""
            SELECT av.answer_id, a.author_id, COUNT(*) AS cnt
            FROM t_answer_vote av JOIN t_answer a ON a.id = av.answer_id
            WHERE av.user_id = #{userId} AND av.value = 1
            GROUP BY av.answer_id, a.author_id
            ORDER BY av.answer_id
            """)
    List<AnswerVoteRow> selectAnswerUpvotesByUser(@Param("userId") Long userId);

    @Select("""
            SELECT a.id, a.question_id, q.author_id AS question_author_id,
                   a.status, a.is_accepted, a.upvote_count
            FROM t_answer a JOIN t_question q ON q.id = a.question_id
            WHERE a.author_id = #{userId} AND a.deleted = 0
            ORDER BY a.id
            """)
    List<UserAnswerRow> selectUserAnswers(@Param("userId") Long userId);

    @Select("""
            <script>
            SELECT a.id, a.author_id, a.status, a.is_accepted, a.upvote_count
            FROM t_answer a WHERE a.deleted = 0 AND a.question_id IN
            <foreach collection="questionIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY a.id
            </script>
            """)
    List<QuestionAnswerRow> selectAnswersByQuestionIds(@Param("questionIds") List<Long> questionIds);

    @Select("SELECT content_md FROM t_post WHERE author_id = #{userId}")
    List<String> selectPostContentByAuthor(@Param("userId") Long userId);

    @Select("SELECT comment_id FROM t_comment_vote WHERE user_id = #{userId} ORDER BY comment_id")
    List<Long> selectPostCommentIdsVotedByUser(@Param("userId") Long userId);

    @Select("SELECT answer_comment_id FROM t_answer_comment_vote WHERE user_id = #{userId} ORDER BY answer_comment_id")
    List<Long> selectAnswerCommentIdsVotedByUser(@Param("userId") Long userId);

    @Select("SELECT question_comment_id FROM t_question_comment_vote WHERE user_id = #{userId} ORDER BY question_comment_id")
    List<Long> selectQuestionCommentIdsVotedByUser(@Param("userId") Long userId);

    // ===== 逻辑删除 =====

    @Update("""
            <script>
            UPDATE t_post SET deleted = 1 WHERE deleted = 0 AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int logicalDeletePosts(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_question SET deleted = 1 WHERE deleted = 0 AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int logicalDeleteQuestions(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_answer SET deleted = 1 WHERE deleted = 0 AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int logicalDeleteAnswers(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_comment SET deleted = 1 WHERE deleted = 0 AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int logicalDeletePostComments(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_answer_comment SET deleted = 1 WHERE deleted = 0 AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int logicalDeleteAnswerComments(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_question_comment SET deleted = 1 WHERE deleted = 0 AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int logicalDeleteQuestionComments(@Param("ids") List<Long> ids);

    // ===== 物理删除关联 =====

    @Delete("""
            <script>
            DELETE FROM t_post_tag WHERE post_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deletePostTags(@Param("ids") List<Long> ids);

    @Delete("""
            <script>
            DELETE FROM t_question_tag WHERE question_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteQuestionTags(@Param("ids") List<Long> ids);

    @Delete("DELETE FROM t_post_like WHERE user_id = #{userId}")
    int deletePostLikesByUser(@Param("userId") Long userId);

    @Delete("""
            <script>
            DELETE FROM t_post_like WHERE post_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deletePostLikesByPostIds(@Param("ids") List<Long> ids);

    @Delete("DELETE FROM t_post_favorite WHERE user_id = #{userId}")
    int deletePostFavoritesByUser(@Param("userId") Long userId);

    @Delete("""
            <script>
            DELETE FROM t_post_favorite WHERE post_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deletePostFavoritesByPostIds(@Param("ids") List<Long> ids);

    @Delete("""
            <script>
            DELETE FROM t_post_view_daily WHERE post_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deletePostViewsByPostIds(@Param("ids") List<Long> ids);

    @Delete("DELETE FROM t_post_view_daily WHERE viewer_key = #{viewerKey}")
    int deletePostViewsByViewer(@Param("viewerKey") String viewerKey);

    @Delete("""
            <script>
            DELETE FROM t_question_view_daily WHERE question_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteQuestionViewsByQuestionIds(@Param("ids") List<Long> ids);

    @Delete("DELETE FROM t_question_view_daily WHERE viewer_key = #{viewerKey}")
    int deleteQuestionViewsByViewer(@Param("viewerKey") String viewerKey);

    @Delete("DELETE FROM t_answer_vote WHERE user_id = #{userId}")
    int deleteAnswerVotesByUser(@Param("userId") Long userId);

    @Delete("""
            <script>
            DELETE FROM t_answer_vote WHERE answer_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteAnswerVotesByAnswerIds(@Param("ids") List<Long> ids);

    @Delete("DELETE FROM t_comment_vote WHERE user_id = #{userId}")
    int deleteCommentVotesByUser(@Param("userId") Long userId);

    @Delete("""
            <script>
            DELETE FROM t_comment_vote WHERE comment_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteCommentVotesByCommentIds(@Param("ids") List<Long> ids);

    @Delete("DELETE FROM t_answer_comment_vote WHERE user_id = #{userId}")
    int deleteAnswerCommentVotesByUser(@Param("userId") Long userId);

    @Delete("""
            <script>
            DELETE FROM t_answer_comment_vote WHERE answer_comment_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteAnswerCommentVotesByCommentIds(@Param("ids") List<Long> ids);

    @Delete("DELETE FROM t_question_comment_vote WHERE user_id = #{userId}")
    int deleteQuestionCommentVotesByUser(@Param("userId") Long userId);

    @Delete("""
            <script>
            DELETE FROM t_question_comment_vote WHERE question_comment_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int deleteQuestionCommentVotesByCommentIds(@Param("ids") List<Long> ids);

    // ===== 标签关注（V52）=====

    /**
     * 该用户关注过的标签 ID（账号清理用；必须在删除关注行<b>之前</b>取，否则拿不到重算范围）。
     *
     * <p>与 {@link #selectTagIdsByPostIds} / {@link #selectTagIdsByQuestionIds} 刻意分开：
     * 那两个是「内容被删导致 post_count / question_count 变化」的范围，
     * 这个只影响 {@code follower_count}，两套集合通常不重合。
     */
    @Select("SELECT tag_id FROM t_tag_follow WHERE user_id = #{userId} ORDER BY tag_id")
    List<Long> selectFollowedTagIdsByUser(@Param("userId") Long userId);

    @Delete("DELETE FROM t_tag_follow WHERE user_id = #{userId}")
    int deleteTagFollowsByUser(@Param("userId") Long userId);

    /** 重算关注人数（COUNT 重算而非增量，与 {@link #recomputeTagCounters} 同口径） */
    @Update("""
            <script>
            UPDATE t_tag t SET t.follower_count = (
                SELECT COUNT(*) FROM t_tag_follow f WHERE f.tag_id = t.id
            ) WHERE t.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int recomputeTagFollowerCounts(@Param("ids") List<Long> ids);

    // ===== 计数重算 =====

    @Update("""
            <script>
            UPDATE t_post p SET
                p.like_count = (SELECT COUNT(*) FROM t_post_like l WHERE l.post_id = p.id),
                p.favorite_count = (SELECT COUNT(*) FROM t_post_favorite f WHERE f.post_id = p.id),
                p.comment_count = (SELECT COUNT(*) FROM t_comment c WHERE c.post_id = p.id AND c.deleted = 0),
                p.hot_score = p.view_count
                    + (SELECT COUNT(*) FROM t_post_like l WHERE l.post_id = p.id) * 5
                    + (SELECT COUNT(*) FROM t_post_favorite f WHERE f.post_id = p.id) * 10
                    + (SELECT COUNT(*) FROM t_comment c WHERE c.post_id = p.id AND c.deleted = 0) * 15
            WHERE p.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int recomputePostCounters(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_answer a SET
                a.upvote_count = (SELECT COUNT(*) FROM t_answer_vote v WHERE v.answer_id = a.id AND v.value = 1),
                a.downvote_count = (SELECT COUNT(*) FROM t_answer_vote v WHERE v.answer_id = a.id AND v.value = -1),
                a.comment_count = (SELECT COUNT(*) FROM t_answer_comment c WHERE c.answer_id = a.id AND c.deleted = 0)
            WHERE a.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int recomputeAnswerCounters(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_comment c SET
                c.upvote_count = (SELECT COUNT(*) FROM t_comment_vote v WHERE v.comment_id = c.id AND v.value = 1),
                c.downvote_count = (SELECT COUNT(*) FROM t_comment_vote v WHERE v.comment_id = c.id AND v.value = -1)
            WHERE c.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int recomputePostCommentVotes(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_answer_comment c SET
                c.upvote_count = (SELECT COUNT(*) FROM t_answer_comment_vote v WHERE v.answer_comment_id = c.id AND v.value = 1),
                c.downvote_count = (SELECT COUNT(*) FROM t_answer_comment_vote v WHERE v.answer_comment_id = c.id AND v.value = -1)
            WHERE c.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int recomputeAnswerCommentVotes(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_question_comment c SET
                c.upvote_count = (SELECT COUNT(*) FROM t_question_comment_vote v WHERE v.question_comment_id = c.id AND v.value = 1),
                c.downvote_count = (SELECT COUNT(*) FROM t_question_comment_vote v WHERE v.question_comment_id = c.id AND v.value = -1)
            WHERE c.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int recomputeQuestionCommentVotes(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_question q SET
                q.answer_count = (SELECT COUNT(*) FROM t_answer a
                                  WHERE a.question_id = q.id AND a.deleted = 0
                                    AND a.status IN ('PUBLISHED', 'HIDDEN')),
                q.comment_count = (SELECT COUNT(*) FROM t_question_comment c
                                   WHERE c.question_id = q.id AND c.deleted = 0),
                q.hot_score = q.view_count
                    + (SELECT COUNT(*) FROM t_answer a
                       WHERE a.question_id = q.id AND a.deleted = 0
                         AND a.status IN ('PUBLISHED', 'HIDDEN')) * 20
                    + CASE WHEN q.accepted_answer_id IS NULL THEN 0 ELSE 50 END
            WHERE q.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int recomputeQuestionCounters(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_question SET accepted_answer_id = NULL
            WHERE accepted_answer_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int clearAcceptedAnswers(@Param("ids") List<Long> answerIds);

    @Update("""
            <script>
            UPDATE t_board b SET
                b.post_count = (SELECT COUNT(*) FROM t_post p
                                WHERE p.board_id = b.id AND p.deleted = 0
                                  AND p.status IN ('PUBLISHED', 'HIDDEN')),
                b.question_count = (SELECT COUNT(*) FROM t_question q
                                    WHERE q.board_id = b.id AND q.deleted = 0
                                      AND q.status IN ('PUBLISHED', 'HIDDEN'))
            WHERE b.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int recomputeBoardCounters(@Param("ids") List<Long> ids);

    @Update("""
            <script>
            UPDATE t_tag t SET
                t.post_count = (SELECT COUNT(*) FROM t_post_tag pt
                                JOIN t_post p ON p.id = pt.post_id
                                WHERE pt.tag_id = t.id AND p.deleted = 0
                                  AND p.status IN ('PUBLISHED', 'HIDDEN')),
                t.question_count = (SELECT COUNT(*) FROM t_question_tag qt
                                    JOIN t_question q ON q.id = qt.question_id
                                    WHERE qt.tag_id = t.id AND q.deleted = 0
                                      AND q.status IN ('PUBLISHED', 'HIDDEN'))
            WHERE t.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int recomputeTagCounters(@Param("ids") List<Long> ids);
}

package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ContentVisibilitySqlTest {

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:visibility_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE t_user (id BIGINT PRIMARY KEY, status VARCHAR(32))");
            statement.execute("CREATE TABLE t_post (id BIGINT PRIMARY KEY, author_id BIGINT, "
                    + "status VARCHAR(32), deleted INT)");
            statement.execute("CREATE TABLE t_question (id BIGINT PRIMARY KEY, author_id BIGINT, "
                    + "status VARCHAR(32), deleted INT)");
            statement.execute("CREATE TABLE t_answer (id BIGINT PRIMARY KEY, question_id BIGINT, "
                    + "author_id BIGINT, status VARCHAR(32), deleted INT)");
            statement.execute("INSERT INTO t_user VALUES (1,'ACTIVE'),(2,'BANNED'),(3,'DISABLED'),(4,'DELETED')");
            statement.execute("INSERT INTO t_post VALUES (11,1,'PUBLISHED',0),(12,2,'PUBLISHED',0),"
                    + "(13,3,'PUBLISHED',0),(14,4,'PUBLISHED',0)");
            statement.execute("INSERT INTO t_question VALUES (21,1,'PUBLISHED',0),(22,1,'PENDING',0),"
                    + "(23,2,'PUBLISHED',0),(24,4,'PUBLISHED',0)");
            statement.execute("INSERT INTO t_answer VALUES (31,21,1,'PUBLISHED',0),(32,21,2,'PUBLISHED',0),"
                    + "(33,21,3,'PUBLISHED',0),(34,21,4,'PUBLISHED',0),(35,22,1,'PUBLISHED',0),"
                    + "(36,23,1,'PUBLISHED',0),(37,24,1,'PUBLISHED',0)");
        }
    }

    @Test
    void postAndQuestionAuthorMatrixKeepsSelfExceptionAndDeletedAuthorsVisible() throws Exception {
        String postSql = sql(PostMapper.class.getDeclaredMethod("selectVisibleById", Long.class, Long.class));
        String questionSql = sql(QuestionMapper.class.getDeclaredMethod("selectVisibleById", Long.class, Long.class));

        for (long id : new long[]{11, 21}) {
            assertThat(visible(sqlFor(postSql, questionSql, id), null)).isTrue();
            assertThat(visible(sqlFor(postSql, questionSql, id), 99L)).isTrue();
        }
        // 12/13：帖子作者被封禁/停用；23：问题作者被封禁 —— 对游客与旁观者都不可见
        for (long id : new long[]{12, 13, 23}) {
            assertThat(visible(sqlFor(postSql, questionSql, id), null)).isFalse();
            assertThat(visible(sqlFor(postSql, questionSql, id), 99L)).isFalse();
        }
        assertThat(visible(sqlFor(postSql, questionSql, 12), 2L)).isTrue();
        assertThat(visible(sqlFor(postSql, questionSql, 13), 3L)).isTrue();
        assertThat(visible(sqlFor(postSql, questionSql, 23), 2L)).isTrue();
        // 22 是 PENDING 但作者正常：状态策略在 service 层（作者可见审核横幅、他人 404），
        // mapper 必须返回该行，否则作者看不到自己的待审内容。
        assertThat(visible(sqlFor(postSql, questionSql, 22), null)).isTrue();
        assertThat(visible(sqlFor(postSql, questionSql, 22), 1L)).isTrue();
        // DELETED 作者的既有内容仍可见（注销只删身份，不追溯删除内容）
        for (long id : new long[]{14, 24}) {
            assertThat(visible(sqlFor(postSql, questionSql, id), null)).isTrue();
            assertThat(visible(sqlFor(postSql, questionSql, id), 99L)).isTrue();
            assertThat(visible(sqlFor(postSql, questionSql, id), 4L)).isTrue();
        }
    }

    @Test
    void answerSqlRequiresPublishedParentAndAppliesBothAuthorExceptions() throws Exception {
        String answerSql = sql(AnswerMapper.class.getDeclaredMethod("selectVisibleById", Long.class, Long.class));

        assertThat(visible(answer(answerSql, 31), null)).isTrue();
        assertThat(visible(answer(answerSql, 32), null)).isFalse();
        assertThat(visible(answer(answerSql, 33), null)).isFalse();
        assertThat(visible(answer(answerSql, 34), null)).isTrue();
        assertThat(visible(answer(answerSql, 35), null)).isFalse();
        assertThat(visible(answer(answerSql, 36), null)).isFalse();
        assertThat(visible(answer(answerSql, 37), null)).isTrue();

        assertThat(visible(answer(answerSql, 32), 2L)).isTrue();
        assertThat(visible(answer(answerSql, 33), 3L)).isTrue();
        assertThat(visible(answer(answerSql, 34), 4L)).isTrue();
        assertThat(visible(answer(answerSql, 36), 2L)).isTrue();
        assertThat(visible(answer(answerSql, 37), 4L)).isTrue();
        assertThat(visible(answer(answerSql, 35), 1L)).isFalse();
        assertThat(visible(answer(answerSql, 36), 1L)).isFalse();
    }

    @Test
    void commentAuthorClauseHidesRestrictedAuthorsButKeepsViewerSelfException() throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE t_comment (id BIGINT PRIMARY KEY, post_id BIGINT, "
                    + "root_id BIGINT, author_id BIGINT)");
            // 41 正常作者 / 42 封禁作者 / 43 停用作者 / 44 已注销（DELETED 不在本条件内，另有 deleted 语义）
            statement.execute("INSERT INTO t_comment VALUES (41,11,NULL,1),(42,11,NULL,2),"
                    + "(43,11,NULL,3),(44,11,NULL,4)");
        }

        assertThat(commentIds(commentQuery(null))).containsExactly(41L, 44L);
        // 被封禁作者本人仍能看到自己的评论，否则本人视角里评论凭空消失
        assertThat(commentIds(commentQuery(2L))).containsExactly(41L, 42L, 44L);
        // 旁观者看不到被封禁/停用作者的评论
        assertThat(commentIds(commentQuery(99L))).containsExactly(41L, 44L);
    }

    @Test
    void commentAuthorClauseBindsViewerIdAsParameterInsteadOfConcatenatingIt() {
        QueryWrapper<com.stellarloft.content.entity.Comment> wrapper = new QueryWrapper<>();
        wrapper.eq("post_id", 11L).isNull("root_id");
        ContentVisibility.applyCommentAuthorVisible(wrapper, 2L);

        String segment = wrapper.getSqlSegment();
        assertThat(segment).contains("NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = author_id")
                .contains("'BANNED','DISABLED'")
                .doesNotContain("author_id = 2");
        // viewerId 必须走 #{} 绑定，不能拼进 SQL 文本
        assertThat(wrapper.getParamNameValuePairs().values()).contains(11L, 2L);
        assertThat(segment).containsPattern("OR author_id = #\\{ew\\.paramNameValuePairs\\.MPGENVAL\\d+}");
    }

    /** 用等价的字面量 SQL 验证条件语义（H2 无法解析 MyBatis-Plus 的 #{} 占位符） */
    private String commentQuery(Long viewerId) {
        String visible = "NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = author_id AND u.status IN ('BANNED','DISABLED'))";
        String authorClause = viewerId == null ? visible : "(" + visible + " OR author_id = " + viewerId + ")";
        return "SELECT id FROM t_comment WHERE post_id = 11 AND root_id IS NULL AND " + authorClause;
    }

    private List<Long> commentIds(String sql) throws Exception {
        List<Long> ids = new java.util.ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            while (result.next()) {
                ids.add(result.getLong(1));
            }
        }
        ids.sort(Long::compareTo);
        return ids;
    }

    private static String sqlFor(String postSql, String questionSql, long id) {
        return id < 20
                ? postSql.replace("#{postId}", Long.toString(id))
                : questionSql.replace("#{questionId}", Long.toString(id));
    }

    private static String answer(String sql, long id) {
        return sql.replace("#{answerId}", Long.toString(id));
    }

    private static String sql(java.lang.reflect.Method method) {
        return String.join(" ", method.getAnnotation(Select.class).value());
    }

    private boolean visible(String sql, Long viewerId) throws Exception {
        String literal = viewerId == null ? "NULL" : viewerId.toString();
        String query = "SELECT COUNT(*) FROM (" + sql.replace("#{viewerId}", literal) + ") visible_rows";
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(query)) {
            result.next();
            return result.getInt(1) == 1;
        }
    }
}

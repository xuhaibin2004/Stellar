package com.stellarloft.content.map;

import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * content 域统计 SQL 口径回归（H2 {@code MODE=MySQL}）。
 *
 * <p>这些口径从治理域 {@code StatisticsMapper} 原样搬迁过来，断言也照搬——
 * 拆分只允许换「谁执行 SQL」，不允许换「数怎么算」。重点仍是三件事：
 * <ul>
 *   <li>可见性：父内容已删除 / 未发布的行一律不计入（否则看板虚高）；</li>
 *   <li>评论 / 投票要跨三张表合并；</li>
 *   <li>帖子趋势按 {@code published_at} 而不是 {@code created_at}。</li>
 * </ul>
 */
class ContentStatisticsMapperTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);

    /** 种数据用独立连接：{@code session.getConnection()} 由 MyBatis 托管，关掉会把会话连接一起关死 */
    private DataSource dataSource;
    private SqlSession session;
    private ContentStatisticsMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:content_stats_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        createSchema(dataSource);
        var configuration = new org.apache.ibatis.session.Configuration(
                new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ContentStatisticsMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(ContentStatisticsMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    @DisplayName("存量：只计可见内容，评论三类合并，待审数三类相加")
    void totalsCountVisibleContentOnly() {
        seedVisibleAndOrphanContent();
        jdbc("INSERT INTO t_post VALUES (90, 0, 'PENDING', NULL, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_question (id, deleted, status, created_at, answer_count, accepted_answer_id)"
                + " VALUES (91, 0, 'PENDING', ?, 0, NULL)", TODAY.atStartOfDay());

        Map<String, Object> totals = mapper.totals();

        assertThat(number(totals, "posts")).isEqualTo(1);
        assertThat(number(totals, "questions")).isEqualTo(1);
        assertThat(number(totals, "answers")).isEqualTo(2);
        assertThat(number(totals, "comments")).isEqualTo(3);
        assertThat(number(totals, "pending_reviews")).isEqualTo(2);
    }

    @Test
    @DisplayName("问答质量：回答率 / 解决率基数来自待审与删除都排除后的已发布问题")
    void qaSummaryCountsAnsweredAndSolved() {
        seedVisibleAndOrphanContent();
        // 已发布问题 1：有 2 个回答、未采纳
        jdbc("UPDATE t_question SET answer_count = 2 WHERE id = 1");
        // 已发布问题 2：有 1 个回答且已采纳
        jdbc("INSERT INTO t_question (id, deleted, status, created_at, answer_count, accepted_answer_id)"
                + " VALUES (5, 0, 'PUBLISHED', ?, 1, 501)", TODAY.atStartOfDay());
        // 未发布 / 已删除的问题不得进入分母
        jdbc("INSERT INTO t_question (id, deleted, status, created_at, answer_count, accepted_answer_id)"
                + " VALUES (6, 0, 'PENDING', ?, 5, 502)", TODAY.atStartOfDay());

        Map<String, Object> qa = mapper.qaSummary();

        assertThat(number(qa, "total")).isEqualTo(2);
        assertThat(number(qa, "answered")).isEqualTo(2);
        assertThat(number(qa, "solved")).isEqualTo(1);
        assertThat(number(qa, "answer_total")).isEqualTo(3);
    }

    @Test
    @DisplayName("问答质量：全空时 SUM 回落 0 而不是 null")
    void qaSummaryOnEmptyTableReturnsZero() {
        Map<String, Object> qa = mapper.qaSummary();

        assertThat(number(qa, "total")).isZero();
        assertThat(number(qa, "answered")).isZero();
        assertThat(number(qa, "solved")).isZero();
        assertThat(number(qa, "answer_total")).isZero();
    }

    @Test
    @DisplayName("平均首答时长按第一条可见回答与提问时间的分钟差取整")
    void avgFirstAnswerMinutesUsesEarliestVisibleAnswer() {
        jdbc("INSERT INTO t_question (id, deleted, status, created_at, answer_count, accepted_answer_id)"
                + " VALUES (1, 0, 'PUBLISHED', ?, 2, NULL)", TODAY.atTime(9, 0));
        jdbc("INSERT INTO t_answer VALUES (1, 1, 0, 'PUBLISHED', ?)", TODAY.atTime(9, 30));
        jdbc("INSERT INTO t_answer VALUES (2, 1, 0, 'PUBLISHED', ?)", TODAY.atTime(10, 0));
        // 未发布的回答不参与首答计算
        jdbc("INSERT INTO t_answer VALUES (3, 1, 0, 'PENDING', ?)", TODAY.atTime(9, 5));

        assertThat(mapper.avgFirstAnswerMinutes()).isEqualTo(30);
    }

    @Test
    @DisplayName("平均首答时长：没有已回答的问题返回 null（前端显示「—」）")
    void avgFirstAnswerMinutesIsNullWithoutAnswers() {
        jdbc("INSERT INTO t_question (id, deleted, status, created_at, answer_count, accepted_answer_id)"
                + " VALUES (1, 0, 'PUBLISHED', ?, 0, NULL)", TODAY.atTime(9, 0));

        assertThat(mapper.avgFirstAnswerMinutes()).isNull();
    }

    @Test
    @DisplayName("评论趋势：三类合并，父内容不可见的行剔除")
    void trendCommentsMergesThreeTablesAndSkipsOrphans() {
        seedVisibleAndOrphanContent();

        List<Map<String, Object>> rows = mapper.trendComments(TODAY.minusDays(1));

        assertThat(rows).hasSize(1);
        assertThat(number(rows.get(0), "c")).isEqualTo(3);
    }

    @Test
    @DisplayName("帖子趋势按 published_at 计（审核通过口径），不是 created_at")
    void trendPostsUsesPublishedAt() {
        // 两篇都是「今天创建」，但一篇今天过审、一篇明天过审：
        // 若按 created_at 计，两篇会挤在今天（c=2）；按 published_at 计则各占一天
        jdbc("INSERT INTO t_post VALUES (1, 0, 'PUBLISHED', ?, ?)",
                TODAY.plusDays(1).atStartOfDay(), TODAY.atStartOfDay());
        jdbc("INSERT INTO t_post VALUES (2, 0, 'PUBLISHED', ?, ?)",
                TODAY.atStartOfDay(), TODAY.atStartOfDay());
        // 已删除 / 未过审的帖子不参与
        jdbc("INSERT INTO t_post VALUES (3, 1, 'PUBLISHED', ?, ?)",
                TODAY.atStartOfDay(), TODAY.atStartOfDay());
        jdbc("INSERT INTO t_post VALUES (4, 0, 'PENDING', NULL, ?)", TODAY.atStartOfDay());

        Map<String, Integer> byDay = mapper.trendPosts(TODAY).stream().collect(
                java.util.stream.Collectors.toMap(
                        row -> String.valueOf(row.get("d")),
                        row -> ((Number) row.get("c")).intValue()));

        assertThat(byDay)
                .containsEntry(TODAY.toString(), 1)
                .containsEntry(TODAY.plusDays(1).toString(), 1);
    }

    @Test
    @DisplayName("浏览趋势：游客与登录用户都算浏览者，活跃用户只算 u: 前缀")
    void visitorTrendsReadDailyViewTables() {
        jdbc("INSERT INTO t_post_view_daily VALUES (1, 1, 'u:1', ?)", TODAY);
        jdbc("INSERT INTO t_post_view_daily VALUES (2, 1, 'g:abc', ?)", TODAY);
        jdbc("INSERT INTO t_post_view_daily VALUES (3, 2, 'u:2', ?)", TODAY);
        jdbc("INSERT INTO t_question_view_daily VALUES (4, 1, 'u:1', ?)", TODAY);
        jdbc("INSERT INTO t_question_view_daily VALUES (5, 1, 'g:def', ?)", TODAY);

        assertThat(number(mapper.trendVisitors(TODAY.minusDays(1)).get(0), "c")).isEqualTo(4);
        assertThat(number(mapper.trendActiveUsers(TODAY.minusDays(1)).get(0), "c")).isEqualTo(2);
    }

    @Test
    @DisplayName("互动：六类全量与近 7 天都排除孤儿行")
    void engagementCountsExcludeOrphanParents() {
        seedVisibleAndOrphanContent();

        Map<String, Object> totals = mapper.engagementTotals();

        assertThat(number(totals, "answer_votes")).isEqualTo(1);
        assertThat(number(totals, "question_comment_votes")).isEqualTo(1);
        assertThat(number(totals, "post_comment_votes")).isEqualTo(1);
        assertThat(number(totals, "answer_comment_votes")).isEqualTo(1);
        assertThat(number(totals, "likes")).isEqualTo(1);
        assertThat(number(totals, "favorites")).isEqualTo(1);
        assertThat(mapper.votesWindow7d(TODAY.minusDays(6))).isEqualTo(4);
        assertThat(mapper.likesWindow7d(TODAY.minusDays(6))).isEqualTo(1);
        assertThat(mapper.favoritesWindow7d(TODAY.minusDays(6))).isEqualTo(1);

        List<Map<String, Object>> trend = mapper.trendVotes(TODAY.minusDays(1));
        assertThat(trend).hasSize(1);
        assertThat(number(trend.get(0), "c")).isEqualTo(4);
    }

    @Test
    @DisplayName("互动：近 7 天窗口外的不计入")
    void engagementWindowsRespectLowerBound() {
        seedVisibleAndOrphanContent();

        assertThat(mapper.votesWindow7d(TODAY.plusDays(1))).isZero();
        assertThat(mapper.likesWindow7d(TODAY.plusDays(1))).isZero();
        assertThat(mapper.favoritesWindow7d(TODAY.plusDays(1))).isZero();
    }

    /** 1 条可见帖子 + 1 条已删帖子；每题各挂一条可见 + 一条孤儿回答；评论 / 投票 / 点赞 / 收藏同理 */
    private void seedVisibleAndOrphanContent() {
        jdbc("INSERT INTO t_post VALUES (1, 0, 'PUBLISHED', ?, ?)",
                TODAY.atStartOfDay(), TODAY.atStartOfDay());
        jdbc("INSERT INTO t_post VALUES (2, 1, 'PUBLISHED', ?, ?)",
                TODAY.atStartOfDay(), TODAY.atStartOfDay());
        jdbc("INSERT INTO t_question (id, deleted, status, created_at, answer_count, accepted_answer_id)"
                + " VALUES (1, 0, 'PUBLISHED', ?, 0, NULL)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_question (id, deleted, status, created_at, answer_count, accepted_answer_id)"
                + " VALUES (2, 1, 'PUBLISHED', ?, 0, NULL)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_answer VALUES (1, 1, 0, 'PUBLISHED', ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_answer VALUES (2, 2, 0, 'PUBLISHED', ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_answer VALUES (3, 1, 1, 'PUBLISHED', ?)", TODAY.atStartOfDay());

        jdbc("INSERT INTO t_comment VALUES (1, 1, 0, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_comment VALUES (2, 2, 0, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_answer_comment VALUES (3, 1, 0, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_answer_comment VALUES (4, 2, 0, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_answer_comment VALUES (5, 3, 0, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_question_comment VALUES (6, 1, 0, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_question_comment VALUES (7, 2, 0, ?)", TODAY.atStartOfDay());

        jdbc("INSERT INTO t_answer_vote VALUES (1, 1, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_answer_vote VALUES (2, 2, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_question_comment_vote VALUES (3, 6, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_question_comment_vote VALUES (4, 7, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_comment_vote VALUES (5, 1, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_comment_vote VALUES (6, 2, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_answer_comment_vote VALUES (7, 3, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_answer_comment_vote VALUES (8, 4, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_post_like VALUES (9, 1, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_post_like VALUES (10, 2, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_post_favorite VALUES (11, 1, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_post_favorite VALUES (12, 2, ?)", TODAY.atStartOfDay());
    }

    private void jdbc(String sql, Object... args) {
        try (Connection connection = dataSource.getConnection();
             var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            statement.executeUpdate();
        } catch (Exception e) {
            throw new IllegalStateException("测试种子数据写入失败: " + sql, e);
        }
    }

    private static int number(Map<String, Object> row, String key) {
        Object value = row.containsKey(key) ? row.get(key) : row.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(key))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static void createSchema(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE t_post (id BIGINT PRIMARY KEY, deleted TINYINT NOT NULL DEFAULT 0,"
                    + " status VARCHAR(16) NOT NULL, published_at DATETIME NULL, created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_question (id BIGINT PRIMARY KEY, deleted TINYINT NOT NULL DEFAULT 0,"
                    + " status VARCHAR(16) NOT NULL, created_at DATETIME NOT NULL,"
                    + " answer_count INT NOT NULL DEFAULT 0, accepted_answer_id BIGINT NULL)");
            statement.execute("CREATE TABLE t_answer (id BIGINT PRIMARY KEY, question_id BIGINT NOT NULL,"
                    + " deleted TINYINT NOT NULL DEFAULT 0, status VARCHAR(16) NOT NULL, created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_comment (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL,"
                    + " deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_answer_comment (id BIGINT PRIMARY KEY, answer_id BIGINT NOT NULL,"
                    + " deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_question_comment (id BIGINT PRIMARY KEY, question_id BIGINT NOT NULL,"
                    + " deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_post_view_daily (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL,"
                    + " viewer_key VARCHAR(80) NOT NULL, view_date DATE NOT NULL)");
            statement.execute("CREATE TABLE t_question_view_daily (id BIGINT PRIMARY KEY, question_id BIGINT NOT NULL,"
                    + " viewer_key VARCHAR(80) NOT NULL, view_date DATE NOT NULL)");
            statement.execute("CREATE TABLE t_answer_vote (id BIGINT PRIMARY KEY, answer_id BIGINT NOT NULL,"
                    + " created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_question_comment_vote (id BIGINT PRIMARY KEY,"
                    + " question_comment_id BIGINT NOT NULL, created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_comment_vote (id BIGINT PRIMARY KEY, comment_id BIGINT NOT NULL,"
                    + " created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_answer_comment_vote (id BIGINT PRIMARY KEY,"
                    + " answer_comment_id BIGINT NOT NULL, created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_post_like (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL,"
                    + " created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_post_favorite (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL,"
                    + " created_at DATETIME NOT NULL)");
        }
    }
}

package com.stellarloft.governance.map;

import com.stellarloft.governance.StellarGovernanceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 统计 SQL 口径集成测试（H2 MySQL 模式；仅建被测查询需要的最小表结构）。
 */
@SpringBootTest(
        classes = StellarGovernanceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.profiles.active=dev",
                "spring.cloud.nacos.discovery.enabled=false",
                "stellar.redis.enabled=false",
                "spring.flyway.enabled=false",
                "spring.task.scheduling.enabled=false",
                "spring.datasource.url=jdbc:h2:mem:statistics_mapper;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
class StatisticsMapperTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);

    @Autowired
    private StatisticsMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetSchema() {
        for (String table : List.of(
                "t_user", "t_post", "t_question", "t_answer", "t_comment",
                "t_answer_comment", "t_question_comment", "t_report",
                "t_post_view_daily", "t_question_view_daily",
                "t_answer_vote", "t_question_comment_vote", "t_comment_vote", "t_answer_comment_vote",
                "t_post_like", "t_post_favorite")) {
            jdbc.execute("DROP TABLE IF EXISTS " + table);
        }
        jdbc.execute("CREATE TABLE t_user (id BIGINT PRIMARY KEY, deleted TINYINT NOT NULL DEFAULT 0,"
                + " status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE', banned_until DATETIME NULL,"
                + " muted_until DATETIME NULL, created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_post (id BIGINT PRIMARY KEY, deleted TINYINT NOT NULL DEFAULT 0,"
                + " status VARCHAR(16) NOT NULL, published_at DATETIME NULL, created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_question (id BIGINT PRIMARY KEY, deleted TINYINT NOT NULL DEFAULT 0,"
                + " status VARCHAR(16) NOT NULL, created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_answer (id BIGINT PRIMARY KEY, question_id BIGINT NOT NULL,"
                + " deleted TINYINT NOT NULL DEFAULT 0, status VARCHAR(16) NOT NULL, created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_comment (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL,"
                + " deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_answer_comment (id BIGINT PRIMARY KEY, answer_id BIGINT NOT NULL,"
                + " deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_question_comment (id BIGINT PRIMARY KEY, question_id BIGINT NOT NULL,"
                + " deleted TINYINT NOT NULL DEFAULT 0, created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_report (id BIGINT PRIMARY KEY, status VARCHAR(16) NOT NULL)");
        jdbc.execute("CREATE TABLE t_post_view_daily (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL,"
                + " viewer_key VARCHAR(80) NOT NULL, view_date DATE NOT NULL)");
        jdbc.execute("CREATE TABLE t_question_view_daily (id BIGINT PRIMARY KEY, question_id BIGINT NOT NULL,"
                + " viewer_key VARCHAR(80) NOT NULL, view_date DATE NOT NULL)");
        jdbc.execute("CREATE TABLE t_answer_vote (id BIGINT PRIMARY KEY, answer_id BIGINT NOT NULL,"
                + " created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_question_comment_vote (id BIGINT PRIMARY KEY,"
                + " question_comment_id BIGINT NOT NULL, created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_comment_vote (id BIGINT PRIMARY KEY, comment_id BIGINT NOT NULL,"
                + " created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_answer_comment_vote (id BIGINT PRIMARY KEY,"
                + " answer_comment_id BIGINT NOT NULL, created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_post_like (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL,"
                + " created_at DATETIME NOT NULL)");
        jdbc.execute("CREATE TABLE t_post_favorite (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL,"
                + " created_at DATETIME NOT NULL)");
    }

    @Test
    void overviewCountsAllCommentTypesAndOnlyActiveBans() {
        seedVisibleAndOrphanContent();

        Map<String, Object> row = mapper.overview();

        assertThat(number(row, "users")).isEqualTo(3);
        assertThat(number(row, "posts")).isEqualTo(1);
        assertThat(number(row, "questions")).isEqualTo(1);
        assertThat(number(row, "answers")).isEqualTo(2);
        assertThat(number(row, "comments")).isEqualTo(3);
        assertThat(number(row, "bannedUsers")).isEqualTo(1);
        assertThat(number(row, "mutedUsers")).isZero();
    }

    @Test
    void trendCommentsMergesThreeTablesAndSkipsOrphans() {
        seedVisibleAndOrphanContent();

        List<Map<String, Object>> rows = mapper.trendComments(TODAY.minusDays(1));

        assertThat(rows).hasSize(1);
        assertThat(number(rows.get(0), "c")).isEqualTo(3);
    }

    @Test
    void engagementCountsExcludeOrphanParents() {
        seedVisibleAndOrphanContent();

        Map<String, Object> totals = mapper.engagementTotals();

        assertThat(number(totals, "answerVotes")).isEqualTo(1);
        assertThat(number(totals, "questionCommentVotes")).isEqualTo(1);
        assertThat(number(totals, "postCommentVotes")).isEqualTo(1);
        assertThat(number(totals, "answerCommentVotes")).isEqualTo(1);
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
    void visitorTrendsReadDailyViewTables() {
        jdbc.update("INSERT INTO t_post_view_daily VALUES (1, 1, 'u:1', ?)", TODAY);
        jdbc.update("INSERT INTO t_post_view_daily VALUES (2, 1, 'g:abc', ?)", TODAY);
        jdbc.update("INSERT INTO t_post_view_daily VALUES (3, 2, 'u:2', ?)", TODAY);
        jdbc.update("INSERT INTO t_question_view_daily VALUES (4, 1, 'u:1', ?)", TODAY);
        jdbc.update("INSERT INTO t_question_view_daily VALUES (5, 1, 'g:def', ?)", TODAY);

        assertThat(number(mapper.trendVisitors(TODAY.minusDays(1)).get(0), "c")).isEqualTo(4);
        assertThat(number(mapper.trendActiveUsers(TODAY.minusDays(1)).get(0), "c")).isEqualTo(2);
    }

    private void seedVisibleAndOrphanContent() {
        jdbc.update("INSERT INTO t_user (id, deleted, status, banned_until, muted_until, created_at)"
                + " VALUES (1, 0, 'ACTIVE', NULL, NULL, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_user (id, deleted, status, banned_until, muted_until, created_at)"
                + " VALUES (2, 0, 'BANNED', NULL, NULL, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_user (id, deleted, status, banned_until, muted_until, created_at)"
                + " VALUES (3, 0, 'BANNED', ?, NULL, ?)",
                java.time.LocalDateTime.now().minusDays(1), TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_user (id, deleted, status, banned_until, muted_until, created_at)"
                + " VALUES (4, 1, 'ACTIVE', NULL, NULL, ?)", TODAY.atStartOfDay());

        jdbc.update("INSERT INTO t_post VALUES (1, 0, 'PUBLISHED', ?, ?)", TODAY.atStartOfDay(), TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_post VALUES (2, 1, 'PUBLISHED', ?, ?)", TODAY.atStartOfDay(), TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_question VALUES (1, 0, 'PUBLISHED', ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_question VALUES (2, 1, 'PUBLISHED', ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_answer VALUES (1, 1, 0, 'PUBLISHED', ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_answer VALUES (2, 2, 0, 'PUBLISHED', ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_answer VALUES (3, 1, 1, 'PUBLISHED', ?)", TODAY.atStartOfDay());

        jdbc.update("INSERT INTO t_comment VALUES (1, 1, 0, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_comment VALUES (2, 2, 0, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_answer_comment VALUES (3, 1, 0, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_answer_comment VALUES (4, 2, 0, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_answer_comment VALUES (5, 3, 0, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_question_comment VALUES (6, 1, 0, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_question_comment VALUES (7, 2, 0, ?)", TODAY.atStartOfDay());

        jdbc.update("INSERT INTO t_answer_vote VALUES (1, 1, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_answer_vote VALUES (2, 2, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_question_comment_vote VALUES (3, 6, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_question_comment_vote VALUES (4, 7, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_comment_vote VALUES (5, 1, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_comment_vote VALUES (6, 2, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_answer_comment_vote VALUES (7, 3, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_answer_comment_vote VALUES (8, 4, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_post_like VALUES (9, 1, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_post_like VALUES (10, 2, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_post_favorite VALUES (11, 1, ?)", TODAY.atStartOfDay());
        jdbc.update("INSERT INTO t_post_favorite VALUES (12, 2, ?)", TODAY.atStartOfDay());
    }

    private static int number(Map<String, Object> row, String key) {
        Object value = row.get(key);
        if (value == null) {
            value = row.entrySet().stream()
                    .filter(entry -> entry.getKey().equalsIgnoreCase(key))
                    .map(Map.Entry::getValue)
                    .findFirst()
                    .orElse(null);
        }
        return ((Number) value).intValue();
    }
}

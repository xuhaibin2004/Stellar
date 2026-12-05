package com.stellarloft.content.map;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V56（{@code t_user.accepted_answer_count}）的 <b>真实脚本</b> 回归（H2 {@code MODE=MySQL}）。
 *
 * <p>与 V54/V55 迁移测试同一模式：直接执行 classpath 里的脚本原文，不维护手抄副本，
 * 防止「测试里的 DDL」与「生产迁移脚本」漂移。
 *
 * <p>覆盖三件事：
 * <ol>
 *   <li>列存在且默认 0（新用户不因历史回填拿到 NULL）；</li>
 *   <li>存量回填口径 = 未删除且 {@code is_accepted = 1} 的回答数（删除的采纳回答不计）；</li>
 *   <li>采纳榜索引 {@code idx_user_accepted_leaderboard} 建成功。</li>
 * </ol>
 */
class V56UserAcceptedAnswerCountMigrationTest {

    private static final String V56_SCRIPT = "db/migration-legacy/V56__user_accepted_answer_count.sql";

    @Test
    void migrationAddsColumnBackfillsAcceptedCountAndCreatesLeaderboardIndex() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        createPreV56Schema(dataSource);

        applyMigration(dataSource, V56_SCRIPT);

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        // 用户 1：2 条被采纳（其中 1 条已删除，不计）
        assertThat(jdbc.queryForObject(
                "SELECT accepted_answer_count FROM t_user WHERE id = 1", Integer.class)).isEqualTo(1);
        // 用户 2：1 条被采纳 + 1 条未采纳
        assertThat(jdbc.queryForObject(
                "SELECT accepted_answer_count FROM t_user WHERE id = 2", Integer.class)).isEqualTo(1);
        // 用户 3：没有被采纳的回答
        assertThat(jdbc.queryForObject(
                "SELECT accepted_answer_count FROM t_user WHERE id = 3", Integer.class)).isZero();

        // 新列 NOT NULL DEFAULT 0：不显式赋值也能插入
        jdbc.update("INSERT INTO t_user (id, username, nickname, answer_count, deleted) "
                + "VALUES (4, 'u4', 'U4', 0, 0)");
        assertThat(jdbc.queryForObject(
                "SELECT accepted_answer_count FROM t_user WHERE id = 4", Integer.class)).isZero();

        // 索引存在（采纳榜的 deleted/status/计数/id 复合索引）
        Integer indexCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES WHERE INDEX_NAME = 'idx_user_accepted_leaderboard'",
                Integer.class);
        assertThat(indexCount).isEqualTo(1);
    }

    private static DriverManagerDataSource dataSource() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:accepted-count-" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    /** V56 之前的 t_user 最小列集（只保留本脚本引用的列，避免与 V1 全量建表重复维护） */
    private static void createPreV56Schema(DriverManagerDataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                CREATE TABLE t_user (
                    id BIGINT PRIMARY KEY,
                    username VARCHAR(32) NOT NULL,
                    nickname VARCHAR(32) NOT NULL,
                    avatar_url VARCHAR(255) NULL,
                    role VARCHAR(16) NOT NULL DEFAULT 'USER',
                    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
                    answer_count INT NOT NULL DEFAULT 0,
                    reputation INT NOT NULL DEFAULT 0,
                    updated_at TIMESTAMP NULL,
                    deleted INT NOT NULL DEFAULT 0
                )
                """);
        jdbc.execute("""
                CREATE TABLE t_answer (
                    id BIGINT PRIMARY KEY,
                    author_id BIGINT NOT NULL,
                    is_accepted INT NOT NULL DEFAULT 0,
                    deleted INT NOT NULL DEFAULT 0
                )
                """);
        jdbc.update("INSERT INTO t_user (id, username, nickname, deleted) VALUES "
                + "(1, 'u1', 'U1', 0), (2, 'u2', 'U2', 0), (3, 'u3', 'U3', 0)");
        jdbc.update("INSERT INTO t_answer (id, author_id, is_accepted, deleted) VALUES "
                // 用户 1：一条有效采纳 + 一条已删除的采纳（回填必须只算前者）
                + "(11, 1, 1, 0), (12, 1, 1, 1),"
                // 用户 2：一条采纳 + 一条未采纳
                + "(21, 2, 1, 0), (22, 2, 0, 0),"
                // 用户 3：只发过未采纳回答
                + "(31, 3, 0, 0)");
    }

    /** 直接执行迁移脚本（剥掉 {@code --} 注释后按分号切分），保证测试与脚本不会漂移 */
    private static void applyMigration(DriverManagerDataSource dataSource, String classpathLocation)
            throws Exception {
        String script = new String(new ClassPathResource(classpathLocation).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        StringBuilder cleaned = new StringBuilder(script.length());
        for (String line : script.split("\n")) {
            if (line.trim().startsWith("--")) {
                continue;
            }
            cleaned.append(line).append('\n');
        }
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            for (String sql : cleaned.toString().split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql);
                }
            }
        }
    }
}

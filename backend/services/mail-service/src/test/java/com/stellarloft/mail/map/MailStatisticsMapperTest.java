package com.stellarloft.mail.map;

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
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * mail 域统计 SQL 口径回归（H2 {@code MODE=MySQL}）。
 *
 * <p>搬迁自治理域 {@code StatisticsMapper} 的投递看板部分，断言口径不变：
 * 近 7 天按 {@code created_at}（入队）计，成功率分母只含 SENT + FAILED（skipped 不拉低），
 * 发信趋势按 {@code sent_at}（终态）计。同时守住「不出 PII」这条线——这些查询里没有 {@code to_email}。
 */
class MailStatisticsMapperTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);

    /** 种数据用独立连接：{@code session.getConnection()} 由 MyBatis 托管，关掉会把会话连接一起关死 */
    private DataSource dataSource;
    private SqlSession session;
    private MailStatisticsMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:mail_stats_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        createSchema(dataSource);
        var configuration = new org.apache.ibatis.session.Configuration(
                new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(MailStatisticsMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(MailStatisticsMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    @DisplayName("状态分布与类别分布按库内字面量原样分组（补零在治理域）")
    void statusAndCategoryDistributionAreRawRows() {
        seedOutbox();

        Map<String, Integer> status = mapper.outboxStatusCounts().stream().collect(Collectors.toMap(
                row -> String.valueOf(row.get("status")),
                row -> ((Number) row.get("c")).intValue()));
        assertThat(status)
                .containsEntry("SENT", 2)
                .containsEntry("FAILED", 1)
                .containsEntry("SKIPPED", 1)
                .containsEntry("PENDING", 1);

        Map<String, Integer> category = mapper.outboxCategoryCounts().stream().collect(Collectors.toMap(
                row -> String.valueOf(row.get("category")),
                row -> ((Number) row.get("c")).intValue()));
        assertThat(category).containsEntry("COMMENT", 4).containsEntry("SECURITY", 1);
    }

    @Test
    @DisplayName("近 7 天窗口：按 created_at 入队时间算，条件聚合一次出三数")
    void outboxWindowCountsByEnqueueTime() {
        seedOutbox();

        Map<String, Object> window = mapper.outboxWindow(TODAY.minusDays(6));

        assertThat(number(window, "sent")).isEqualTo(2);
        assertThat(number(window, "failed")).isEqualTo(1);
        assertThat(number(window, "skipped")).isEqualTo(1);
    }

    @Test
    @DisplayName("硬退信只算 failure_class = PERMANENT；抑制数是物理行数")
    void hardBounceAndSuppressionCounts() {
        seedOutbox();
        jdbc("INSERT INTO t_email_suppression VALUES (1)");
        jdbc("INSERT INTO t_email_suppression VALUES (2)");

        assertThat(mapper.hardBounceCount()).isEqualTo(1);
        assertThat(mapper.suppressionCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("平均尝试次数只算 SENT 行，一位小数")
    void avgAttemptsOnlyCountsSentRows() {
        seedOutbox();

        // SENT 行 attempts = 1 与 3 → 平均 2.0
        assertThat(mapper.avgAttemptsSent()).isEqualTo(2.0);
    }

    @Test
    @DisplayName("平均尝试次数：无 SENT 行时为 null（前端显示「—」）")
    void avgAttemptsIsNullWithoutSentRows() {
        jdbc("INSERT INTO t_email_outbox VALUES (1, 'PENDING', 'COMMENT', 0, ?, NULL, NULL)",
                TODAY.atStartOfDay());

        assertThat(mapper.avgAttemptsSent()).isNull();
    }

    @Test
    @DisplayName("发信趋势按 sent_at 终态日计，未 SENT 的行不参与")
    void trendEmailsSentUsesSentAt() {
        seedOutbox();

        var rows = mapper.trendEmailsSent(TODAY.minusDays(1));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("c", 2L);
    }

    /** 5 行覆盖四种终态：SENT×2（各 1 / 3 次尝试）、FAILED×1、SKIPPED×1、PENDING×1 */
    private void seedOutbox() {
        jdbc("INSERT INTO t_email_outbox VALUES (1, 'SENT', 'COMMENT', 1, ?, ?, NULL)",
                TODAY.atStartOfDay(), TODAY.atTime(9, 0));
        jdbc("INSERT INTO t_email_outbox VALUES (2, 'SENT', 'COMMENT', 3, ?, ?, NULL)",
                TODAY.atStartOfDay(), TODAY.atTime(10, 0));
        jdbc("INSERT INTO t_email_outbox VALUES (3, 'FAILED', 'COMMENT', 5, ?, NULL, 'PERMANENT')",
                TODAY.atStartOfDay());
        jdbc("INSERT INTO t_email_outbox VALUES (4, 'SKIPPED', 'COMMENT', 0, ?, NULL, NULL)",
                TODAY.atStartOfDay());
        jdbc("INSERT INTO t_email_outbox VALUES (5, 'PENDING', 'SECURITY', 0, ?, NULL, NULL)",
                TODAY.minusDays(30).atStartOfDay());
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
            statement.execute("CREATE TABLE t_email_outbox (id BIGINT PRIMARY KEY, status VARCHAR(16) NOT NULL,"
                    + " category VARCHAR(16) NOT NULL, attempts INT NOT NULL DEFAULT 0,"
                    + " created_at DATETIME NOT NULL, sent_at DATETIME NULL, failure_class VARCHAR(16) NULL)");
            statement.execute("CREATE TABLE t_email_suppression (id BIGINT PRIMARY KEY)");
        }
    }
}

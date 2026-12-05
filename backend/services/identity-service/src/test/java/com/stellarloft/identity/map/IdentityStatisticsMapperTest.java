package com.stellarloft.identity.map;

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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * identity 域统计 SQL 口径回归（H2 {@code MODE=MySQL}）。
 *
 * <p>搬迁自治理域 {@code StatisticsMapper} 的用户 / 账号生命周期部分，断言口径不变：
 * 「生效封禁」= 状态为 BANNED 且（永久 或 未到期），已到期但定时任务还没回写的行不算；
 * 待确认注销只算未消费且未过期的 DELETE_ACCOUNT 令牌。
 */
class IdentityStatisticsMapperTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);

    /** 种数据用独立连接：{@code session.getConnection()} 由 MyBatis 托管，关掉会把会话连接一起关死 */
    private DataSource dataSource;
    private SqlSession session;
    private IdentityStatisticsMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:identity_stats_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        createSchema(dataSource);
        var configuration = new org.apache.ibatis.session.Configuration(
                new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(IdentityStatisticsMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(IdentityStatisticsMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    @DisplayName("用户规模：注销与未注销分开，永久封禁算生效、已过期封禁不算")
    void userCountersSeparatesDeletedAndActivePunishments() {
        jdbc("INSERT INTO t_user VALUES (1, 0, 'ACTIVE', NULL, NULL, NULL, NULL, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_user VALUES (2, 0, 'BANNED', NULL, NULL, NULL, NULL, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_user VALUES (3, 0, 'BANNED', ?, NULL, NULL, NULL, ?)",
                LocalDateTime.now().minusDays(1), TODAY.atStartOfDay());
        jdbc("INSERT INTO t_user VALUES (4, 1, 'ACTIVE', NULL, NULL, NULL, NULL, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_user VALUES (5, 0, 'ACTIVE', NULL, ?, NULL, ?, ?)",
                LocalDateTime.now().plusDays(1), TODAY.atStartOfDay(), TODAY.atStartOfDay());

        Map<String, Object> counters = mapper.userCounters();

        assertThat(number(counters, "users_total")).isEqualTo(4);
        assertThat(number(counters, "users_deleted")).isEqualTo(1);
        // 用户 2 永久封禁 + 用户 3 已过期（不计）→ 1
        assertThat(number(counters, "banned_users")).isEqualTo(1);
        assertThat(number(counters, "muted_users")).isEqualTo(1);
        assertThat(number(counters, "two_factor_enabled")).isZero();
        assertThat(number(counters, "email_verified")).isEqualTo(1);
    }

    @Test
    @DisplayName("空库时六个计数全 0（COUNT 不会返回 null）")
    void userCountersOnEmptyTableAreZero() {
        Map<String, Object> counters = mapper.userCounters();

        assertThat(number(counters, "users_total")).isZero();
        assertThat(number(counters, "users_deleted")).isZero();
        assertThat(number(counters, "banned_users")).isZero();
        assertThat(number(counters, "muted_users")).isZero();
        assertThat(number(counters, "two_factor_enabled")).isZero();
        assertThat(number(counters, "email_verified")).isZero();
    }

    @Test
    @DisplayName("新增用户趋势按 created_at 分日，已注销用户不计入")
    void trendNewUsersGroupsByDayAndSkipsDeleted() {
        jdbc("INSERT INTO t_user VALUES (1, 0, 'ACTIVE', NULL, NULL, NULL, NULL, ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_user VALUES (2, 0, 'ACTIVE', NULL, NULL, NULL, NULL, ?)", TODAY.atTime(18, 0));
        jdbc("INSERT INTO t_user VALUES (3, 0, 'ACTIVE', NULL, NULL, NULL, NULL, ?)",
                TODAY.minusDays(1).atStartOfDay());
        jdbc("INSERT INTO t_user VALUES (4, 1, 'ACTIVE', NULL, NULL, NULL, NULL, ?)", TODAY.atStartOfDay());

        var rows = mapper.trendNewUsers(TODAY.minusDays(1));

        assertThat(rows).hasSize(2);
        // 顺序不参与断言（GROUP BY 的返回顺序不是契约），只比「哪天几号人」
        assertThat(rows.stream().collect(java.util.stream.Collectors.toMap(
                row -> String.valueOf(row.get("d")),
                row -> ((Number) row.get("c")).intValue())))
                .containsEntry(TODAY.toString(), 2)
                .containsEntry(TODAY.minusDays(1).toString(), 1);
    }

    @Test
    @DisplayName("待确认注销：只算未消费且未过期的 DELETE_ACCOUNT 令牌")
    void pendingDeletionCountRequiresUnusedUnexpiredDeleteToken() {
        LocalDateTime future = LocalDateTime.now().plusHours(1);
        jdbc("INSERT INTO t_account_token VALUES (1, 'DELETE_ACCOUNT', NULL, ?)", future);
        // 已消费
        jdbc("INSERT INTO t_account_token VALUES (2, 'DELETE_ACCOUNT', ?, ?)", LocalDateTime.now(), future);
        // 已过期
        jdbc("INSERT INTO t_account_token VALUES (3, 'DELETE_ACCOUNT', NULL, ?)",
                LocalDateTime.now().minusHours(1));
        // 用途不同
        jdbc("INSERT INTO t_account_token VALUES (4, 'VERIFY_EMAIL', NULL, ?)", future);

        assertThat(mapper.pendingDeletionCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("导出：状态分布原始行 + 近 7 天窗口")
    void exportStatusCountsAndWindow() {
        jdbc("INSERT INTO t_account_export VALUES (1, 'COMPLETED', ?)", TODAY.minusDays(2).atStartOfDay());
        jdbc("INSERT INTO t_account_export VALUES (2, 'COMPLETED', ?)", TODAY.atStartOfDay());
        jdbc("INSERT INTO t_account_export VALUES (3, 'FAILED', ?)", TODAY.minusDays(20).atStartOfDay());
        jdbc("INSERT INTO t_account_export VALUES (4, 'RUNNING', ?)", TODAY.minusDays(1).atStartOfDay());

        assertThat(mapper.exportStatusCounts())
                .hasSize(3)
                .anySatisfy(row -> assertThat(row).containsEntry("status", "COMPLETED").containsEntry("c", 2L));
        assertThat(mapper.exportWindow7d(TODAY.minusDays(6))).isEqualTo(3);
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
            statement.execute("CREATE TABLE t_user (id BIGINT PRIMARY KEY, deleted TINYINT NOT NULL DEFAULT 0,"
                    + " status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE', banned_until DATETIME NULL,"
                    + " muted_until DATETIME NULL, totp_enabled_at DATETIME NULL,"
                    + " email_verified_at DATETIME NULL, created_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_account_token (id BIGINT PRIMARY KEY, purpose VARCHAR(32) NOT NULL,"
                    + " used_at DATETIME NULL, expires_at DATETIME NOT NULL)");
            statement.execute("CREATE TABLE t_account_export (id BIGINT PRIMARY KEY, status VARCHAR(16) NOT NULL,"
                    + " created_at DATETIME NOT NULL)");
        }
    }
}

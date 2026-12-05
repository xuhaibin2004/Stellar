package com.stellarloft.governance.map;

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
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 治理域统计 SQL 口径回归（H2 {@code MODE=MySQL}，只建治理域自己的两张表）。
 *
 * <p>垂直拆分后本 Mapper 只剩「举报 + 治理动作」两块，用户 / 内容 / 邮件维度已下沉到
 * 数据所有者服务，对应的口径回归搬到了
 * {@code IdentityStatisticsMapperTest} / {@code ContentStatisticsMapperTest} /
 * {@code MailStatisticsMapperTest}。
 */
class StatisticsMapperTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);

    /** 种数据用独立连接：{@code session.getConnection()} 由 MyBatis 托管，关掉会把会话连接一起关死 */
    private DataSource dataSource;
    private SqlSession session;
    private StatisticsMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:governance_stats_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        createSchema(dataSource);
        var configuration = new org.apache.ibatis.session.Configuration(
                new Environment("test", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(StatisticsMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(StatisticsMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    @DisplayName("待处理举报只算 PENDING")
    void pendingReportCountOnlyCountsPending() {
        jdbc("INSERT INTO t_report VALUES (1, 'PENDING')");
        jdbc("INSERT INTO t_report VALUES (2, 'PENDING')");
        jdbc("INSERT INTO t_report VALUES (3, 'ACCEPTED')");
        jdbc("INSERT INTO t_report VALUES (4, 'REJECTED')");

        assertThat(mapper.pendingReportCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("举报分布按状态原样分组，补零交给 Service 层")
    void reportDistributionGroupsByStatus() {
        jdbc("INSERT INTO t_report VALUES (1, 'PENDING')");
        jdbc("INSERT INTO t_report VALUES (2, 'ACCEPTED')");
        jdbc("INSERT INTO t_report VALUES (3, 'ACCEPTED')");

        Map<String, Integer> distribution = mapper.reportDistribution().stream()
                .collect(java.util.stream.Collectors.toMap(
                        row -> String.valueOf(value(row, "status")),
                        row -> ((Number) value(row, "c")).intValue()));

        assertThat(distribution)
                .containsEntry("PENDING", 1)
                .containsEntry("ACCEPTED", 2)
                .doesNotContainKey("REJECTED");
    }

    @Test
    @DisplayName("治理动作数按窗口起点过滤（窗口由调用方给，Mapper 不碰时钟）")
    void actionsSinceFiltersByWindowStart() {
        jdbc("INSERT INTO t_moderation_log VALUES (1, ?)", TODAY.minusDays(3).atStartOfDay());
        jdbc("INSERT INTO t_moderation_log VALUES (2, ?)", TODAY.minusDays(1).atStartOfDay());
        jdbc("INSERT INTO t_moderation_log VALUES (3, ?)", TODAY.minusDays(20).atStartOfDay());

        assertThat(mapper.actionsSince(TODAY.minusDays(6))).isEqualTo(2);
        assertThat(mapper.actionsSince(TODAY.minusDays(30))).isEqualTo(3);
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

    private static Object value(Map<String, Object> row, String key) {
        if (row.containsKey(key)) {
            return row.get(key);
        }
        return row.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(key))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    private static void createSchema(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE t_report (id BIGINT PRIMARY KEY, status VARCHAR(16) NOT NULL)");
            statement.execute("CREATE TABLE t_moderation_log (id BIGINT PRIMARY KEY, created_at DATETIME NOT NULL)");
        }
    }
}

package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.stellarloft.identity.map.LoginAuditMapper;
import com.stellarloft.identity.service.AccountLoginHistoryService;
import com.stellarloft.identity.vo.LoginHistoryResponse;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 登录历史自主查询的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL} + 真实 MyBatis-Plus
 * {@code selectPage} 分页拦截器，与生产 {@code MyBatisPlusConfig} 同口径）。
 *
 * <p>为什么不能只靠 Mockito：Wrapper 强制 {@code user_id = ?} 的隔离语义、
 * {@code created_at DESC, id DESC} 的同秒稳定序、分页 COUNT 都在 SQL 层——
 * Mock 全绿而 Wrapper 漏写 eq(userId) 就是越权事故。
 *
 * <p>本测试按 V26 建表后<b>逐字执行 V45__login_audit_user_query_index.sql 的三条语句</b>：
 * 兼做迁移 DDL 在 H2 MODE=MySQL 下的语法回归，并验证删除旧 {@code idx_user_time}
 * 后新覆盖索引接棒、查询语义不变。迁移 SQL 改动时必须同步更新 {@link #V45_STATEMENTS}。
 */
class AccountLoginHistorySqlTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);

    /** V45__login_audit_user_query_index.sql 的逐字副本（去掉注释与分号） */
    private static final String[] V45_STATEMENTS = {
            "ALTER TABLE t_login_audit ADD INDEX idx_user_created_id (user_id, created_at, id)",
            "ALTER TABLE t_login_audit ADD INDEX idx_user_result_created_id (user_id, result, created_at, id)",
            "ALTER TABLE t_login_audit DROP INDEX idx_user_time"};

    private DataSource dataSource;
    private SqlSession session;
    private AccountLoginHistoryService service;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:login_history_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            // 按 V26__login_audit.sql 建表（含旧索引 idx_user_time）
            st.execute("CREATE TABLE t_login_audit ("
                    + "id BIGINT NOT NULL,"
                    + "user_id BIGINT NULL,"
                    + "account_masked VARCHAR(64) NOT NULL,"
                    + "result VARCHAR(16) NOT NULL,"
                    + "reason VARCHAR(32) NULL,"
                    + "client_ip VARCHAR(45) NOT NULL,"
                    + "user_agent VARCHAR(255) NULL,"
                    + "created_at DATETIME NOT NULL,"
                    + "PRIMARY KEY (id),"
                    + "KEY idx_user_time (user_id, created_at))");
            for (String sql : V45_STATEMENTS) {
                st.execute(sql);
            }
        }

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        // 手工装配（非 Spring 容器）必须显式补上雪花 ID 生成器（参照 BlockServiceImplSqlTest）
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        configuration.addInterceptor(interceptor);
        configuration.addMapper(LoginAuditMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);

        service = new AccountLoginHistoryServiceImpl(session.getMapper(LoginAuditMapper.class), 30,
                Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void returnsOnlyOwnRowsEvenWhenMaskedAccountsCollide() throws Exception {
        // 三行 account_masked 完全相同：user 7 本人、他人 user 8、限流/不存在账号的 NULL user_id
        insert(100L, 7L, "a***@example.com", "SUCCESS", null, "203.0.113.7", "UA", NOW.minusHours(1));
        insert(101L, 8L, "a***@example.com", "SUCCESS", null, "203.0.113.8", "UA", NOW.minusHours(1));
        insert(102L, null, "a***@example.com", "RATE_LIMITED", "TOO_MANY_REQUESTS",
                "203.0.113.9", "UA", NOW.minusHours(1));

        LoginHistoryResponse response = service.list(7L, 1, 50, null, null);

        assertThat(response.total()).isEqualTo(1);
        assertThat(response.list())
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.id()).isEqualTo(100L);
                    assertThat(item.ipMasked()).isEqualTo("203.0.113.*");
                    assertThat(item.accountMasked()).isEqualTo("a***@example.com");
                });
    }

    @Test
    void sortsByCreatedAtDescThenIdDescWithinSameSecond() throws Exception {
        insert(300L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusMinutes(5).withNano(0));
        insert(301L, 7L, "a***", "FAILED", "BAD_CREDENTIALS", "203.0.113.7", null,
                NOW.minusMinutes(6).withNano(0));
        // 与 301 同一秒、id 更大：必须排在 301 前面（先 CHALLENGE 后 SUCCESS 场景）
        insert(302L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null,
                NOW.minusMinutes(6).withNano(0));
        insert(303L, 7L, "a***", "CHALLENGE", "TWO_FACTOR_REQUIRED", "203.0.113.7", null,
                NOW.minusMinutes(10).withNano(0));

        LoginHistoryResponse response = service.list(7L, 1, 50, null, null);

        assertThat(response.total()).isEqualTo(4);
        assertThat(response.list()).extracting(item -> item.id())
                .containsExactly(300L, 302L, 301L, 303L);
    }

    @Test
    void resultFilterUsesWhitelistValue() throws Exception {
        insert(400L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusMinutes(1));
        insert(401L, 7L, "a***", "FAILED", "BAD_CREDENTIALS", "203.0.113.7", null, NOW.minusMinutes(2));
        insert(402L, 7L, "a***", "FAILED", "TWO_FACTOR_INVALID", "203.0.113.7", null, NOW.minusMinutes(3));
        insert(403L, 7L, "a***", "BLOCKED", "ACCOUNT_DISABLED", "203.0.113.7", null, NOW.minusMinutes(4));

        LoginHistoryResponse failed = service.list(7L, 1, 50, "FAILED", null);
        assertThat(failed.total()).isEqualTo(2);
        assertThat(failed.list()).extracting(item -> item.id()).containsExactly(401L, 402L);
        assertThat(failed.list()).allSatisfy(item -> assertThat(item.result()).isEqualTo("FAILED"));
    }

    @Test
    void pagesStablyAcrossPagesWithAccurateTotal() throws Exception {
        // id 500 最新（NOW-1min），504 最旧（NOW-5min）：倒序分页应为 500→504
        for (int i = 0; i < 5; i++) {
            insert(500L + i, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusMinutes(i + 1));
        }

        LoginHistoryResponse page1 = service.list(7L, 1, 2, null, null);
        assertThat(page1.total()).isEqualTo(5);
        assertThat(page1.list()).extracting(item -> item.id()).containsExactly(500L, 501L);

        LoginHistoryResponse page2 = service.list(7L, 2, 2, null, null);
        assertThat(page2.list()).extracting(item -> item.id()).containsExactly(502L, 503L);

        LoginHistoryResponse page3 = service.list(7L, 3, 2, null, null);
        assertThat(page3.list()).extracting(item -> item.id()).containsExactly(504L);
    }

    @Test
    void daysParameterIsClampedToRetentionWindow() throws Exception {
        AccountLoginHistoryService shortRetention = new AccountLoginHistoryServiceImpl(
                session.getMapper(LoginAuditMapper.class), 2, Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
        insert(700L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusDays(1));
        insert(701L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusDays(3));

        LoginHistoryResponse response = shortRetention.list(7L, 1, 50, null, 5);

        // days=5 超出保留窗口 2 天：实际按 min(days, retentionDays)=2 截断过滤
        assertThat(response.retentionDays()).isEqualTo(2);
        assertThat(response.total()).isEqualTo(1);
        assertThat(response.list()).extracting(item -> item.id()).containsExactly(700L);
    }

    @Test
    void daysCutoffExcludesRowsBeyondWindow() throws Exception {
        insert(600L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusDays(1));
        insert(601L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusDays(10));

        LoginHistoryResponse within7Days = service.list(7L, 1, 50, null, 7);
        assertThat(within7Days.total()).isEqualTo(1);
        assertThat(within7Days.list()).extracting(item -> item.id()).containsExactly(600L);

        // retentionDays=30：days=30 全窗口可查，retentionDays 字段原样透出
        assertThat(within7Days.retentionDays()).isEqualTo(30);
        LoginHistoryResponse fullWindow = service.list(7L, 1, 50, null, 30);
        assertThat(fullWindow.total()).isEqualTo(2);
    }

    private void insert(long id, Long userId, String accountMasked, String result, String reason,
                        String clientIp, String userAgent, LocalDateTime createdAt) throws SQLException {
        String sql = "INSERT INTO t_login_audit "
                + "(id, user_id, account_masked, result, reason, client_ip, user_agent, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            if (userId == null) {
                ps.setNull(2, Types.BIGINT);
            } else {
                ps.setLong(2, userId);
            }
            ps.setString(3, accountMasked);
            ps.setString(4, result);
            ps.setString(5, reason);
            ps.setString(6, clientIp);
            ps.setString(7, userAgent);
            ps.setObject(8, createdAt);
            ps.executeUpdate();
        }
    }
}

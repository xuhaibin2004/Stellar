package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.map.LoginAuditMapper;
import com.stellarloft.identity.service.AdminLoginAuditService;
import com.stellarloft.identity.vo.AdminLoginAuditItem;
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
 * 后台登录审计检索的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL} + 真实 MyBatis-Plus
 * {@code selectPage} 分页拦截器）。
 *
 * <p>重点验证 Mockito 覆盖不了的语义：{@code user_id IS NULL}（unmatchedOnly）能捞出
 * 撞库 / 纯 IP 探测样本、clientIp 精确匹配不误伤更长 IP、accountMasked 右前缀命中、
 * 时间窗与 {@code created_at DESC, id DESC} 稳定序。
 *
 * <p>本测试按 V26 建表后<b>逐字执行 V45 与 V47__login_audit_and_moderation_log_indexes.sql
 * 中 t_login_audit 的语句</b>：兼做迁移 DDL 在 H2 MODE=MySQL 下的语法回归。
 * 迁移 SQL 改动时必须同步更新 {@link #V45_STATEMENTS} 与 {@link #V47_STATEMENTS}。
 */
class AdminLoginAuditSqlTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);

    /** V45__login_audit_user_query_index.sql 的逐字副本（去掉注释与分号） */
    private static final String[] V45_STATEMENTS = {
            "ALTER TABLE t_login_audit ADD INDEX idx_user_created_id (user_id, created_at, id)",
            "ALTER TABLE t_login_audit ADD INDEX idx_user_result_created_id (user_id, result, created_at, id)",
            "ALTER TABLE t_login_audit DROP INDEX idx_user_time"};

    /** V47 中 t_login_audit 语句的逐字副本（去掉注释与分号） */
    private static final String[] V47_STATEMENTS = {
            "ALTER TABLE t_login_audit ADD INDEX idx_login_audit_result_created_id (result, created_at, id)"};

    private DataSource dataSource;
    private SqlSession session;
    private AdminLoginAuditService service;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:admin_login_audit_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            // 按 V26__login_audit.sql 建表（含旧索引 idx_user_time，供 V45 回归删除）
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
            for (String sql : V47_STATEMENTS) {
                st.execute(sql);
            }
        }

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        configuration.addInterceptor(interceptor);
        configuration.addMapper(LoginAuditMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);

        service = new AdminLoginAuditServiceImpl(session.getMapper(LoginAuditMapper.class), 30,
                Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void unmatchedOnlySurfacesUserlessProbeRowsOnly() throws Exception {
        // 正常用户登录 + 撞库/限流产生的 user_id IS NULL 探测样本
        insert(100L, 7L, "a***@example.com", "SUCCESS", null, "203.0.113.7", null, NOW.minusHours(1));
        insert(101L, null, "ghost***@nowhere.com", "FAILED", "BAD_CREDENTIALS", "203.0.113.9", null, NOW.minusHours(2));
        insert(102L, null, "a***@example.com", "RATE_LIMITED", "TOO_MANY_REQUESTS", "203.0.113.9", null,
                NOW.minusHours(1));

        PageResult<AdminLoginAuditItem> response = service.page(null, true, null, null, null, null, null, null, 1, 50);

        assertThat(response.total()).isEqualTo(2);
        assertThat(response.list()).extracting(AdminLoginAuditItem::id).containsExactly(102L, 101L);
        assertThat(response.list()).allSatisfy(item -> {
            assertThat(item.userId()).isNull();
            assertThat(item.ipMasked()).isEqualTo("203.0.113.*");
        });
    }

    @Test
    void resultAndReasonFiltersHitPrecisely() throws Exception {
        insert(200L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusMinutes(1));
        insert(201L, 7L, "a***", "FAILED", "BAD_CREDENTIALS", "203.0.113.7", null, NOW.minusMinutes(2));
        insert(202L, 7L, "a***", "FAILED", "TWO_FACTOR_INVALID", "203.0.113.7", null, NOW.minusMinutes(3));

        PageResult<AdminLoginAuditItem> failed = service.page(7L, false, "FAILED", null, null, null, null, null, 1, 50);
        assertThat(failed.total()).isEqualTo(2);
        assertThat(failed.list()).extracting(AdminLoginAuditItem::id).containsExactly(201L, 202L);

        PageResult<AdminLoginAuditItem> badCredentials = service.page(7L, false, "FAILED", "BAD_CREDENTIALS",
                null, null, null, null, 1, 50);
        assertThat(badCredentials.total()).isEqualTo(1);
        assertThat(badCredentials.list()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(201L);
            assertThat(item.resultLabel()).isEqualTo("登录失败");
            assertThat(item.reasonLabel()).isEqualTo("账号或密码不正确");
        });
    }

    @Test
    void clientIpFilterIsExactMatchNeverPrefix() throws Exception {
        insert(300L, 7L, "a***", "FAILED", "BAD_CREDENTIALS", "203.0.113.9", null, NOW.minusMinutes(1));
        insert(301L, 8L, "b***", "FAILED", "BAD_CREDENTIALS", "203.0.113.90", null, NOW.minusMinutes(2));
        insert(302L, null, "c***", "FAILED", "BAD_CREDENTIALS", "203.0.113.9", null, NOW.minusMinutes(3));

        PageResult<AdminLoginAuditItem> response = service.page(null, false, null, null, "203.0.113.9", null,
                null, null, 1, 50);

        // 精确匹配：绝不能因前缀相同误伤 203.0.113.90
        assertThat(response.total()).isEqualTo(2);
        assertThat(response.list()).extracting(AdminLoginAuditItem::id).containsExactly(300L, 302L);
    }

    @Test
    void accountMaskedPrefixMatchesWithoutWildcards() throws Exception {
        insert(400L, 7L, "138****1234", "SUCCESS", null, "203.0.113.7", null, NOW.minusMinutes(1));
        insert(401L, 8L, "139****1234", "SUCCESS", null, "203.0.113.7", null, NOW.minusMinutes(2));

        PageResult<AdminLoginAuditItem> prefixed = service.page(null, false, null, null, null, "138****",
                null, null, 1, 50);
        assertThat(prefixed.total()).isEqualTo(1);
        assertThat(prefixed.list()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(400L);
            assertThat(item.userId()).isEqualTo(7L);
        });

        PageResult<AdminLoginAuditItem> exact = service.page(null, false, null, null, null, "139****1234",
                null, null, 1, 50);
        assertThat(exact.total()).isEqualTo(1);
        assertThat(exact.list()).singleElement().satisfies(item -> assertThat(item.id()).isEqualTo(401L));
    }

    @Test
    void windowFiltersWithStableOrderAndPagination() throws Exception {
        // id 500 最新（NOW-1min）→ 504 最旧（NOW-9min）；NOW-8min 之后仅三条在窗口内
        for (int i = 0; i < 5; i++) {
            insert(500L + i, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusMinutes(i + 1));
        }
        insert(505L, 7L, "a***", "FAILED", "BAD_CREDENTIALS", "203.0.113.7", null, NOW.minusMinutes(9));

        PageResult<AdminLoginAuditItem> windowed = service.page(7L, false, null, null, null, null,
                NOW.minusMinutes(4), NOW.minusMinutes(1), 1, 2);
        assertThat(windowed.total()).isEqualTo(4);
        assertThat(windowed.list()).extracting(AdminLoginAuditItem::id).containsExactly(500L, 501L);

        PageResult<AdminLoginAuditItem> page2 = service.page(7L, false, null, null, null, null,
                NOW.minusMinutes(4), NOW.minusMinutes(1), 2, 2);
        assertThat(page2.list()).extracting(AdminLoginAuditItem::id).containsExactly(502L, 503L);
    }

    @Test
    void defaultWindowIsLastSevenDaysFromFixedClock() throws Exception {
        insert(600L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusHours(1));
        insert(601L, 7L, "a***", "SUCCESS", null, "203.0.113.7", null, NOW.minusDays(8));

        PageResult<AdminLoginAuditItem> response = service.page(7L, false, null, null, null, null, null, null, 1, 50);

        // 未传 from/to：默认 [now-7d, now]，8 天前的行被排除
        assertThat(response.total()).isEqualTo(1);
        assertThat(response.list()).singleElement().satisfies(item -> assertThat(item.id()).isEqualTo(600L));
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

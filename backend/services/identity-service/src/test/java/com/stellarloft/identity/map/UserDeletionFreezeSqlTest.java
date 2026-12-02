package com.stellarloft.identity.map;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.stellarloft.identity.entity.User;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V54 注销冻结的 <b>真实 SQL</b> 回归（H2 {@code MODE=MySQL} + 真实 MyBatis-Plus）。
 *
 * <p>覆盖 {@link UserMapper#freezeForDeletion} 的语义：
 * 只有 ACTIVE 行能被冻结（条件更新），冻结后写 {@code deletion_frozen_at} 并清空封禁/禁言字段；
 * 已停用 / 已封禁 / 已逻辑删除的行一律命中 0 行，账号状态不被覆写。
 *
 * <p>列集与 V54 之后的 {@code t_user} 对齐（V54 只新增一个可空列）。
 */
class UserDeletionFreezeSqlTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 9, 30);
    private static final long USER_ID = 7L;
    private static final String REASON = "账号注销进行中";

    private UnpooledDataSource dataSource;
    private SqlSession session;
    private UserMapper userMapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:user-freeze-" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        createSchema(dataSource);
        Environment environment = new Environment("test", new JdbcTransactionFactory(), dataSource);
        MybatisConfiguration configuration = new MybatisConfiguration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        configuration.addMapper(UserMapper.class);
        SqlSessionFactory factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        userMapper = session.getMapper(UserMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void activeAccountIsFrozenAndPenaltyColumnsAreCleared() throws Exception {
        insert(USER_ID, User.STATUS_ACTIVE, 0);

        assertThat(userMapper.freezeForDeletion(USER_ID, NOW, REASON)).isEqualTo(1);

        User frozen = userMapper.selectByIdForUpdate(USER_ID);
        assertThat(frozen.getStatus()).isEqualTo(User.STATUS_DISABLED);
        assertThat(frozen.getDeletionFrozenAt()).isEqualTo(NOW);
        assertThat(frozen.getPunishReason()).isEqualTo(REASON);
        assertThat(frozen.getBannedUntil()).isNull();
        assertThat(frozen.getMutedUntil()).isNull();
    }

    @Test
    void secondFreezeIsRejectedBecauseAccountIsNoLongerActive() throws Exception {
        insert(USER_ID, User.STATUS_ACTIVE, 0);
        assertThat(userMapper.freezeForDeletion(USER_ID, NOW, REASON)).isEqualTo(1);

        // 幂等续跑靠 deletion_frozen_at 判定，而不是重复冻结
        assertThat(userMapper.freezeForDeletion(USER_ID, NOW.plusMinutes(5), "again")).isZero();

        User frozen = userMapper.selectByIdForUpdate(USER_ID);
        assertThat(frozen.getDeletionFrozenAt()).isEqualTo(NOW);
        assertThat(frozen.getPunishReason()).isEqualTo(REASON);
    }

    @Test
    void adminDisabledAccountIsNotFrozenAndMarkerStaysNull() throws Exception {
        insert(USER_ID, User.STATUS_DISABLED, 0);

        // 管理员停用同样是 DISABLED，但没有 V54 标记 → 不得被注销流程接管
        assertThat(userMapper.freezeForDeletion(USER_ID, NOW, REASON)).isZero();

        User untouched = userMapper.selectByIdForUpdate(USER_ID);
        assertThat(untouched.getStatus()).isEqualTo(User.STATUS_DISABLED);
        assertThat(untouched.getDeletionFrozenAt()).isNull();
    }

    @Test
    void bannedAccountIsNotFrozen() throws Exception {
        insert(USER_ID, User.STATUS_BANNED, 0);

        assertThat(userMapper.freezeForDeletion(USER_ID, NOW, REASON)).isZero();
        User untouched = userMapper.selectByIdForUpdate(USER_ID);
        assertThat(untouched.getStatus()).isEqualTo(User.STATUS_BANNED);
        assertThat(untouched.getDeletionFrozenAt()).isNull();
        assertThat(untouched.getBannedUntil()).isNotNull();
    }

    @Test
    void logicallyDeletedAccountIsNotFrozen() throws Exception {
        insert(USER_ID, User.STATUS_ACTIVE, 1);

        assertThat(userMapper.freezeForDeletion(USER_ID, NOW, REASON)).isZero();
        assertThat(deletedFlag(USER_ID)).isEqualTo(1);
        assertThat(deletionFrozenAt(USER_ID)).isNull();
    }

    private static void createSchema(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE t_user (
                        id BIGINT PRIMARY KEY,
                        status VARCHAR(16) NOT NULL,
                        banned_until TIMESTAMP NULL,
                        muted_until TIMESTAMP NULL,
                        punish_reason VARCHAR(255) NULL,
                        deletion_frozen_at TIMESTAMP NULL,
                        deleted INT NOT NULL DEFAULT 0
                    )
                    """);
        }
    }

    private void insert(long id, String status, int deleted) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO t_user (id, status, banned_until, muted_until, punish_reason,
                                         deletion_frozen_at, deleted)
                     VALUES (?,?,?,?,?,?,?)
                     """)) {
            statement.setLong(1, id);
            statement.setString(2, status);
            if (User.STATUS_BANNED.equals(status)) {
                statement.setTimestamp(3, Timestamp.valueOf(NOW.plusDays(7)));
            } else {
                statement.setTimestamp(3, null);
            }
            statement.setTimestamp(4, null);
            statement.setString(5, "历史处罚原因");
            statement.setTimestamp(6, null);
            statement.setInt(7, deleted);
            statement.executeUpdate();
        }
    }

    private int deletedFlag(long id) throws Exception {
        return queryInt("SELECT deleted FROM t_user WHERE id = ?", id);
    }

    private Timestamp deletionFrozenAt(long id) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT deletion_frozen_at FROM t_user WHERE id = ?")) {
            query.setLong(1, id);
            try (ResultSet result = query.executeQuery()) {
                assertThat(result.next()).isTrue();
                return result.getTimestamp(1);
            }
        }
    }

    private int queryInt(String sql, long id) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement(sql)) {
            query.setLong(1, id);
            try (ResultSet result = query.executeQuery()) {
                assertThat(result.next()).isTrue();
                return result.getInt(1);
            }
        }
    }
}

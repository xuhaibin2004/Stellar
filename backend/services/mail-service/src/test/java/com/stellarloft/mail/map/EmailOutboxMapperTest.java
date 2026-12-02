package com.stellarloft.mail.map;

import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class EmailOutboxMapperTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 12, 0);
    private UnpooledDataSource dataSource;
    private SqlSession session;
    private EmailOutboxMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE t_email_outbox (
                        id BIGINT PRIMARY KEY,
                        user_id BIGINT NULL,
                        to_email VARCHAR(254) NOT NULL,
                        category VARCHAR(16) NOT NULL,
                        template_code VARCHAR(16) NOT NULL,
                        subject VARCHAR(200) NOT NULL,
                        body_text TEXT NOT NULL,
                        body_html TEXT NULL,
                        unsubscribe_url VARCHAR(500) NULL,
                        one_click_url VARCHAR(500) NULL,
                        status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
                        claim_token VARCHAR(36) NULL,
                        lease_until DATETIME NULL,
                        delivery_started_at DATETIME NULL,
                        attempts INT NOT NULL DEFAULT 0,
                        next_attempt_at DATETIME NOT NULL,
                        deferred_until DATETIME NULL,
                        last_error VARCHAR(200) NULL,
                        failure_class VARCHAR(16) NULL,
                        dedupe_key VARCHAR(80) NOT NULL UNIQUE,
                        notification_id BIGINT NULL,
                        created_at DATETIME NOT NULL,
                        updated_at DATETIME NOT NULL,
                        sent_at DATETIME NULL
                    )
                    """);
        }
        Configuration configuration = new Configuration(new Environment("test",
                new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(EmailOutboxMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(EmailOutboxMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void claimCreatesLeaseAndIncrementsAttempts() throws Exception {
        insert(1L, "PENDING", null, null, 0);

        assertThat(mapper.claim(1L, "worker-a", NOW, NOW.plusMinutes(2))).isEqualTo(1);
        assertThat(mapper.claim(1L, "worker-b", NOW, NOW.plusMinutes(2))).isZero();

        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT status, claim_token, attempts, delivery_started_at FROM t_email_outbox WHERE id=1");
             ResultSet result = query.executeQuery()) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString("status")).isEqualTo("SENDING");
            assertThat(result.getString("claim_token")).isEqualTo("worker-a");
            assertThat(result.getInt("attempts")).isEqualTo(1);
            assertThat(result.getTimestamp("delivery_started_at")).isNull();
        }
    }

    @Test
    void expiredStartedLeaseBecomesUnknownAndNeverCleaned() throws Exception {
        insert(1L, "SENDING", "worker-a", NOW.minusMinutes(1), 1);
        execute("UPDATE t_email_outbox SET delivery_started_at=? WHERE id=1", NOW.minusMinutes(2));

        assertThat(mapper.recoverStuck(NOW)).isEqualTo(1);
        assertThat(status(1L)).isEqualTo("DELIVERY_UNKNOWN");
        execute("UPDATE t_email_outbox SET created_at=? WHERE id=1", NOW.minusDays(90));
        assertThat(mapper.cleanup(NOW.minusDays(30), 500)).isZero();
        assertThat(status(1L)).isEqualTo("DELIVERY_UNKNOWN");
    }

    @Test
    void expiredUnstartedLeaseReturnsToPending() throws Exception {
        insert(1L, "SENDING", "worker-a", NOW.minusMinutes(1), 1);

        assertThat(mapper.recoverStuck(NOW)).isEqualTo(1);
        assertThat(status(1L)).isEqualTo("PENDING");
    }

    @Test
    void staleTokenCannotConfirmSentOrRenewLease() throws Exception {
        insert(1L, "SENDING", "worker-a", NOW.plusMinutes(1), 1);

        assertThat(mapper.renewLease(1L, "worker-b", NOW, NOW.plusMinutes(3))).isZero();
        assertThat(mapper.markSent(1L, "worker-b", NOW)).isZero();
        assertThat(status(1L)).isEqualTo("SENDING");
        assertThat(mapper.markDeliveryStarted(1L, "worker-a", NOW)).isEqualTo(1);
        assertThat(mapper.markSent(1L, "worker-a", NOW)).isEqualTo(1);
        assertThat(status(1L)).isEqualTo("SENT");
    }

    @Test
    void cleanupHonorsLimitSoCallersCanDrainBacklogInBatches() throws Exception {
        for (long id = 1; id <= 5; id++) {
            insert(id, "SENT", null, null, 1);
            execute("UPDATE t_email_outbox SET created_at=? WHERE id=" + id, NOW.minusDays(90));
        }
        // 未过保留期 / 非终态的行都不能被删
        insert(6L, "SENT", null, null, 1);
        insert(7L, "DELIVERY_UNKNOWN", null, null, 1);
        execute("UPDATE t_email_outbox SET created_at=? WHERE id=7", NOW.minusDays(90));

        assertThat(mapper.cleanup(NOW.minusDays(30), 2)).isEqualTo(2);
        assertThat(mapper.cleanup(NOW.minusDays(30), 2)).isEqualTo(2);
        assertThat(mapper.cleanup(NOW.minusDays(30), 2)).isEqualTo(1);
        // 删不满一批即表示已清空
        assertThat(mapper.cleanup(NOW.minusDays(30), 2)).isZero();
        assertThat(status(6L)).isEqualTo("SENT");
        assertThat(status(7L)).isEqualTo("DELIVERY_UNKNOWN");
    }

    @Test
    void registrationCodeRowWithNullUserIsScheduledAndCleaned() throws Exception {
        // V40：注册验证码在账号创建前发出，user_id 为 NULL 也必须能正常参与调度与保留期清理
        insertWithNullUser(1L, "PENDING");

        assertThat(mapper.findPendingIds(NOW, 10)).containsExactly(1L);
        assertThat(mapper.claim(1L, "worker-a", NOW, NOW.plusMinutes(2))).isEqualTo(1);

        execute("UPDATE t_email_outbox SET status='SENT', created_at=? WHERE id=1", NOW.minusDays(90));
        assertThat(mapper.cleanup(NOW.minusDays(30), 500)).isEqualTo(1);
    }

    /**
     * P0-3a：注销清理必须同时命中「该用户的行」与「同邮箱的匿名注册验证码行」，
     * 且不得误删其他邮箱的匿名行、也不得误删同邮箱其他账号的行。
     */
    @Test
    void accountCleanupDeletesUserRowsAndSameEmailAnonymousRowsOnly() throws Exception {
        insertRow(1L, 7L, "user.name@example.com", "SECURITY");
        // V40 写入侧保留调用方原始大小写，清理侧按小写归一比较
        insertRow(2L, null, "User.Name@Example.com", "REGISTER_CODE");
        insertRow(3L, null, "someone.else@example.com", "REGISTER_CODE");
        // 同邮箱的另一个账号：只能由它自己的 deleteByUserId 删除
        insertRow(4L, 8L, "user.name@example.com", "SECURITY");

        assertThat(mapper.deleteByUserId(7L)).isEqualTo(1);
        assertThat(mapper.deleteAnonymousByEmail("user.name@example.com")).isEqualTo(1);

        assertThat(exists(1L)).isFalse();
        assertThat(exists(2L)).isFalse();
        assertThat(exists(3L)).isTrue();
        assertThat(exists(4L)).isTrue();

        // 幂等：同一邮箱再清一次不会命中任何行
        assertThat(mapper.deleteAnonymousByEmail("user.name@example.com")).isZero();
    }

    @Test
    void anonymousCleanupNeverTouchesRowsOwnedByAUser() throws Exception {
        insertRow(1L, 7L, "user.name@example.com", "SECURITY");

        // 即使邮箱完全一致，user_id 非空的行也不归这个删除语句管
        assertThat(mapper.deleteAnonymousByEmail("user.name@example.com")).isZero();
        assertThat(exists(1L)).isTrue();
    }

    private void insertRow(long id, Long userId, String toEmail, String templateCode) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO t_email_outbox
                     (id,user_id,to_email,category,template_code,subject,body_text,status,attempts,
                      next_attempt_at,dedupe_key,created_at,updated_at)
                     VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                     """)) {
            statement.setLong(1, id);
            if (userId == null) {
                statement.setNull(2, java.sql.Types.BIGINT);
            } else {
                statement.setLong(2, userId);
            }
            statement.setString(3, toEmail);
            statement.setString(4, "SECURITY");
            statement.setString(5, templateCode);
            statement.setString(6, "s");
            statement.setString(7, "b");
            statement.setString(8, "PENDING");
            statement.setInt(9, 0);
            statement.setTimestamp(10, Timestamp.valueOf(NOW.minusMinutes(5)));
            statement.setString(11, "key:" + id);
            statement.setTimestamp(12, Timestamp.valueOf(NOW.minusMinutes(5)));
            statement.setTimestamp(13, Timestamp.valueOf(NOW.minusMinutes(5)));
            statement.executeUpdate();
        }
    }

    private boolean exists(long id) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT COUNT(*) FROM t_email_outbox WHERE id=?")) {
            query.setLong(1, id);
            try (ResultSet result = query.executeQuery()) {
                assertThat(result.next()).isTrue();
                return result.getInt(1) > 0;
            }
        }
    }

    private void insertWithNullUser(long id, String status) throws Exception {        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO t_email_outbox
                     (id,user_id,to_email,category,template_code,subject,body_text,status,attempts,
                      next_attempt_at,dedupe_key,created_at,updated_at)
                     VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                     """)) {
            statement.setLong(1, id);
            statement.setNull(2, java.sql.Types.BIGINT);
            statement.setString(3, "a@b.com");
            statement.setString(4, "SECURITY");
            statement.setString(5, "REGISTER_CODE");
            statement.setString(6, "s");
            statement.setString(7, "b");
            statement.setString(8, status);
            statement.setInt(9, 0);
            statement.setTimestamp(10, Timestamp.valueOf(NOW.minusMinutes(5)));
            statement.setString(11, "key:" + id);
            statement.setTimestamp(12, Timestamp.valueOf(NOW.minusMinutes(5)));
            statement.setTimestamp(13, Timestamp.valueOf(NOW.minusMinutes(5)));
            statement.executeUpdate();
        }
    }

    private void insert(long id, String status, String token, LocalDateTime lease, int attempts) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO t_email_outbox
                     (id,user_id,to_email,category,template_code,subject,body_text,status,claim_token,
                      lease_until,attempts,next_attempt_at,dedupe_key,created_at,updated_at)
                     VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                     """)) {
            statement.setLong(1, id);
            statement.setLong(2, 7L);
            statement.setString(3, "a@b.com");
            statement.setString(4, "TEST");
            statement.setString(5, "TEST");
            statement.setString(6, "s");
            statement.setString(7, "b");
            statement.setString(8, status);
            statement.setString(9, token);
            statement.setTimestamp(10, lease == null ? null : Timestamp.valueOf(lease));
            statement.setInt(11, attempts);
            statement.setTimestamp(12, Timestamp.valueOf(NOW.minusMinutes(5)));
            statement.setString(13, "key:" + id);
            statement.setTimestamp(14, Timestamp.valueOf(NOW.minusMinutes(5)));
            statement.setTimestamp(15, Timestamp.valueOf(NOW.minusMinutes(5)));
            statement.executeUpdate();
        }
    }

    private String status(long id) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement("SELECT status FROM t_email_outbox WHERE id=?")) {
            query.setLong(1, id);
            try (ResultSet result = query.executeQuery()) {
                assertThat(result.next()).isTrue();
                return result.getString(1);
            }
        }
    }

    private void execute(String sql, LocalDateTime value) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.valueOf(value));
            statement.executeUpdate();
        }
    }
}

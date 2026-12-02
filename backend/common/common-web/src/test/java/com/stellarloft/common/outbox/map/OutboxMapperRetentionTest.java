package com.stellarloft.common.outbox.map;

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

/**
 * 保留期清理的 SQL 语义：必须真的按 {@code limit} 截断，调用方才能靠「删不满一批」判断已清空。
 */
class OutboxMapperRetentionTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 4, 15);

    private UnpooledDataSource dataSource;
    private SqlSession session;
    private OutboxMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE t_event_outbox (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        event_id CHAR(36) NOT NULL,
                        producer VARCHAR(32) NOT NULL,
                        topic VARCHAR(32) NOT NULL,
                        event_type VARCHAR(64) NOT NULL,
                        aggregate_key VARCHAR(96) NOT NULL,
                        payload TEXT NOT NULL,
                        status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
                        attempts INT NOT NULL DEFAULT 0,
                        next_retry_at DATETIME NOT NULL,
                        claim_id CHAR(36) NULL,
                        last_error VARCHAR(500) NULL,
                        created_at DATETIME NOT NULL,
                        updated_at DATETIME NOT NULL,
                        sent_at DATETIME NULL
                    )
                    """);
            statement.execute("""
                    CREATE TABLE t_event_inbox (
                        consumer VARCHAR(32) NOT NULL,
                        event_id CHAR(36) NOT NULL,
                        received_at DATETIME NOT NULL,
                        PRIMARY KEY (consumer, event_id)
                    )
                    """);
        }
        Configuration configuration = new Configuration(new Environment("test",
                new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(OutboxMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(OutboxMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void deleteSentBeforeHonorsLimitSoCallersCanDrainInBatches() throws Exception {
        for (int i = 0; i < 5; i++) {
            insertOutbox("content", "SENT", NOW.minusDays(90), NOW.minusDays(90));
        }
        // 未过保留期 / 非 SENT 的行都不能被删
        insertOutbox("content", "SENT", NOW.minusDays(1), NOW.minusDays(1));
        insertOutbox("content", "FAILED", NOW.minusDays(90), NOW.minusDays(90));
        insertOutbox("identity", "SENT", NOW.minusDays(90), NOW.minusDays(90));

        assertThat(mapper.deleteSentBefore("content", NOW.minusDays(7), 2)).isEqualTo(2);
        assertThat(mapper.deleteSentBefore("content", NOW.minusDays(7), 2)).isEqualTo(2);
        assertThat(mapper.deleteSentBefore("content", NOW.minusDays(7), 2)).isEqualTo(1);
        // 删不满一批即表示已清空
        assertThat(mapper.deleteSentBefore("content", NOW.minusDays(7), 2)).isZero();
        assertThat(countOutbox("content", "SENT")).isEqualTo(1);
        assertThat(countOutbox("content", "FAILED")).isEqualTo(1);
        assertThat(countOutbox("identity", "SENT")).isEqualTo(1);
    }

    @Test
    void deleteFailedBeforeOnlyTouchesFailedRowsOlderThanCutoff() throws Exception {
        insertOutbox("governance", "FAILED", NOW.minusDays(60), NOW.minusDays(60));
        insertOutbox("governance", "FAILED", NOW.minusDays(60), NOW.minusDays(5));
        insertOutbox("governance", "SENT", NOW.minusDays(60), NOW.minusDays(60));

        // 判定用 updated_at：最近还在重试的行即使 created_at 很旧也不能删
        assertThat(mapper.deleteFailedBefore("governance", NOW.minusDays(30), 10)).isEqualTo(1);
        assertThat(countOutbox("governance", "FAILED")).isEqualTo(1);
        assertThat(countOutbox("governance", "SENT")).isEqualTo(1);
    }

    @Test
    void deleteInboxBeforeHonorsLimitAndConsumerScope() throws Exception {
        for (int i = 0; i < 3; i++) {
            insertInbox("notification", NOW.minusDays(60));
        }
        insertInbox("notification", NOW.minusDays(1));
        insertInbox("content", NOW.minusDays(60));

        assertThat(mapper.deleteInboxBefore("notification", NOW.minusDays(30), 2)).isEqualTo(2);
        assertThat(mapper.deleteInboxBefore("notification", NOW.minusDays(30), 2)).isEqualTo(1);
        assertThat(mapper.deleteInboxBefore("notification", NOW.minusDays(30), 2)).isZero();
        assertThat(countInbox("notification")).isEqualTo(1);
        assertThat(countInbox("content")).isEqualTo(1);
    }

    @Test
    void deletesOnlyExpiredSkippedRowsAndReplaysOnlyFailedRowsForTheProducer() throws Exception {
        insertOutbox("content", "SKIPPED", NOW.minusDays(30), NOW.minusDays(30));
        insertOutbox("content", "SKIPPED", NOW.minusDays(1), NOW.minusDays(1));
        insertOutbox("content", "FAILED", NOW.minusDays(10), NOW.minusDays(10));

        assertThat(mapper.deleteSkippedBefore("content", NOW.minusDays(7), 1)).isEqualTo(1);
        assertThat(mapper.countByStatus("content", "SKIPPED")).isEqualTo(1);
        var failed = mapper.selectFailed("content", 1, 0).get(0);
        assertThat(mapper.selectFailed("content", 1, 1)).isEmpty();
        assertThat(mapper.replayFailed(failed.getId(), "identity", NOW)).isZero();
        assertThat(mapper.replayFailed(failed.getId(), "content", NOW)).isEqualTo(1);
        assertThat(mapper.replayFailed(failed.getId(), "content", NOW)).isZero();
        assertThat(mapper.selectById(failed.getId()).getStatus()).isEqualTo("PENDING");
        assertThat(mapper.selectById(failed.getId()).getAttempts()).isZero();
    }

    private void insertOutbox(String producer, String status,
                              LocalDateTime createdAt, LocalDateTime updatedAt) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO t_event_outbox
                     (event_id,producer,topic,event_type,aggregate_key,payload,status,attempts,
                      next_retry_at,created_at,updated_at,sent_at)
                     VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                     """)) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, producer);
            statement.setString(3, "NOTIFICATION_EVENT");
            statement.setString(4, "COMMENT_REPLY");
            statement.setString(5, "user:7");
            statement.setString(6, "{}");
            statement.setString(7, status);
            statement.setInt(8, 1);
            statement.setTimestamp(9, Timestamp.valueOf(createdAt));
            statement.setTimestamp(10, Timestamp.valueOf(createdAt));
            statement.setTimestamp(11, Timestamp.valueOf(updatedAt));
            statement.setTimestamp(12, "SENT".equals(status) ? Timestamp.valueOf(updatedAt) : null);
            statement.executeUpdate();
        }
    }

    private void insertInbox(String consumer, LocalDateTime receivedAt) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO t_event_inbox(consumer,event_id,received_at) VALUES (?,?,?)")) {
            statement.setString(1, consumer);
            statement.setString(2, UUID.randomUUID().toString());
            statement.setTimestamp(3, Timestamp.valueOf(receivedAt));
            statement.executeUpdate();
        }
    }

    private int countOutbox(String producer, String status) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT COUNT(*) FROM t_event_outbox WHERE producer=? AND status=?")) {
            query.setString(1, producer);
            query.setString(2, status);
            try (ResultSet result = query.executeQuery()) {
                assertThat(result.next()).isTrue();
                return result.getInt(1);
            }
        }
    }

    private int countInbox(String consumer) throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT COUNT(*) FROM t_event_inbox WHERE consumer=?")) {
            query.setString(1, consumer);
            try (ResultSet result = query.executeQuery()) {
                assertThat(result.next()).isTrue();
                return result.getInt(1);
            }
        }
    }
}

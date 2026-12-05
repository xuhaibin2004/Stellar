package com.stellarloft.common.outbox.map;

import com.stellarloft.common.outbox.OutboxMessage;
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
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Outbox 回写乐观围栏的 <b>真实 SQL</b> 回归（H2 {@code MODE=MySQL} + 真实 MyBatis）。
 *
 * <p>语义：四条回写（markSent / markSkipped / markFailed / markRetry）只允许
 * 「仍持有本次认领」的实例改动终态，即必须同时满足 {@code status = 'SENDING'} 与
 * {@code claim_id = 本次认领值}。慢投递期间行被 {@code recoverStuck} 回收或被实例 B 认领后，
 * 旧实例的回写必须命中 0 行且不覆写任何列。
 */
class OutboxMapperFenceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 0);
    private static final String CLAIM_A = "claim-a";
    private static final String CLAIM_B = "claim-b";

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
    void markSentRequiresSendingStatusAndMatchingClaimId() throws Exception {
        long id = insertPending();
        assertThat(mapper.markSending(id, CLAIM_A, NOW)).isEqualTo(1);

        // 错误 claimId：0 行，行仍是 SENDING 且 claim_id 未被清空
        assertThat(mapper.markSent(id, CLAIM_B, NOW.plusMinutes(1))).isZero();
        OutboxMessage untouched = mapper.selectById(id);
        assertThat(untouched.getStatus()).isEqualTo("SENDING");
        assertThat(untouched.getClaimId()).isEqualTo(CLAIM_A);
        assertThat(untouched.getSentAt()).isNull();

        // 正确 claimId：成功置 SENT 并清空 claim_id
        assertThat(mapper.markSent(id, CLAIM_A, NOW.plusMinutes(2))).isEqualTo(1);
        OutboxMessage sent = mapper.selectById(id);
        assertThat(sent.getStatus()).isEqualTo("SENT");
        assertThat(sent.getClaimId()).isNull();
        assertThat(sent.getSentAt()).isNotNull();
    }

    @Test
    void markSentOnPendingRowIsRejectedEvenWithMatchingClaimId() throws Exception {
        long id = insertPending();

        // 未认领（PENDING）的行不能被直接置为 SENT，否则会绕过 markSending 的抢占
        assertThat(mapper.markSent(id, CLAIM_A, NOW)).isZero();
        assertThat(mapper.selectById(id).getStatus()).isEqualTo("PENDING");
    }

    @Test
    void markSkippedRequiresFence() throws Exception {
        long id = insertPending();
        assertThat(mapper.markSending(id, CLAIM_A, NOW)).isEqualTo(1);

        assertThat(mapper.markSkipped(id, CLAIM_B, "foreign", NOW)).isZero();
        OutboxMessage untouched = mapper.selectById(id);
        assertThat(untouched.getStatus()).isEqualTo("SENDING");
        assertThat(untouched.getLastError()).isNull();

        assertThat(mapper.markSkipped(id, CLAIM_A, "target gone", NOW)).isEqualTo(1);
        OutboxMessage skipped = mapper.selectById(id);
        assertThat(skipped.getStatus()).isEqualTo("SKIPPED");
        assertThat(skipped.getClaimId()).isNull();
        assertThat(skipped.getLastError()).isEqualTo("target gone");
    }

    @Test
    void markFailedRequiresFence() throws Exception {
        long id = insertPending();
        assertThat(mapper.markSending(id, CLAIM_A, NOW)).isEqualTo(1);

        assertThat(mapper.markFailed(id, CLAIM_B, "foreign", NOW)).isZero();
        OutboxMessage untouched = mapper.selectById(id);
        assertThat(untouched.getStatus()).isEqualTo("SENDING");
        assertThat(untouched.getLastError()).isNull();

        assertThat(mapper.markFailed(id, CLAIM_A, "bad payload", NOW)).isEqualTo(1);
        OutboxMessage failed = mapper.selectById(id);
        assertThat(failed.getStatus()).isEqualTo("FAILED");
        assertThat(failed.getClaimId()).isNull();
        assertThat(failed.getLastError()).isEqualTo("bad payload");
    }

    @Test
    void markRetryRequiresFenceAndDoesNotTouchAttemptsOnMismatch() throws Exception {
        long id = insertPending();
        assertThat(mapper.markSending(id, CLAIM_A, NOW)).isEqualTo(1);

        assertThat(mapper.markRetry(id, CLAIM_B, 1, NOW.plusMinutes(1), "foreign", NOW)).isZero();
        OutboxMessage untouched = mapper.selectById(id);
        assertThat(untouched.getStatus()).isEqualTo("SENDING");
        assertThat(untouched.getAttempts()).isZero();
        assertThat(untouched.getClaimId()).isEqualTo(CLAIM_A);
        assertThat(untouched.getLastError()).isNull();

        assertThat(mapper.markRetry(id, CLAIM_A, 1, NOW.plusMinutes(1), "temporary", NOW)).isEqualTo(1);
        OutboxMessage retried = mapper.selectById(id);
        assertThat(retried.getStatus()).isEqualTo("PENDING");
        assertThat(retried.getClaimId()).isNull();
        assertThat(retried.getAttempts()).isEqualTo(1);
        assertThat(retried.getLastError()).isEqualTo("temporary");
    }

    /**
     * 端到端租约丢失：A 认领后行被 recoverStuck 回收 → B 重新认领并置终态 →
     * A 迟到的回写必须 0 行，绝不能把 B 的结果覆盖掉。
     */
    @Test
    void staleClaimCannotOverwriteResultOfNewOwner() throws Exception {
        long id = insertPending();
        assertThat(mapper.markSending(id, CLAIM_A, NOW)).isEqualTo(1);

        // A 的租约超时，被扫描任务回收为 PENDING（只回收本 producer 的队列）
        assertThat(mapper.recoverStuck("content", NOW.plusMinutes(10), NOW.plusMinutes(5))).isEqualTo(1);
        OutboxMessage recovered = mapper.selectById(id);
        assertThat(recovered.getStatus()).isEqualTo("PENDING");
        assertThat(recovered.getClaimId()).isNull();

        // 实例 B 重新认领并投递成功
        assertThat(mapper.markSending(id, CLAIM_B, NOW.plusMinutes(11))).isEqualTo(1);
        assertThat(mapper.markSent(id, CLAIM_B, NOW.plusMinutes(12))).isEqualTo(1);

        // A 迟到的四种回写全部落空
        assertThat(mapper.markSent(id, CLAIM_A, NOW.plusMinutes(13))).isZero();
        assertThat(mapper.markSkipped(id, CLAIM_A, "late skip", NOW.plusMinutes(13))).isZero();
        assertThat(mapper.markFailed(id, CLAIM_A, "late fail", NOW.plusMinutes(13))).isZero();
        assertThat(mapper.markRetry(id, CLAIM_A, 1, NOW.plusMinutes(14), "late retry", NOW.plusMinutes(13)))
                .isZero();

        OutboxMessage finalRow = mapper.selectById(id);
        assertThat(finalRow.getStatus()).isEqualTo("SENT");
        assertThat(finalRow.getClaimId()).isNull();
        assertThat(finalRow.getAttempts()).isZero();
        assertThat(finalRow.getLastError()).isNull();
    }

    private long insertPending() throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT INTO t_event_outbox
                     (event_id,producer,topic,event_type,aggregate_key,payload,status,attempts,
                      next_retry_at,created_at,updated_at,sent_at)
                     VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                     """, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, "content");
            statement.setString(3, "NOTIFICATION_EVENT");
            statement.setString(4, "COMMENT_REPLY");
            statement.setString(5, "user:7");
            statement.setString(6, "{}");
            statement.setString(7, "PENDING");
            statement.setInt(8, 0);
            statement.setTimestamp(9, Timestamp.valueOf(NOW.minusMinutes(1)));
            statement.setTimestamp(10, Timestamp.valueOf(NOW.minusMinutes(1)));
            statement.setTimestamp(11, Timestamp.valueOf(NOW.minusMinutes(1)));
            statement.setTimestamp(12, null);
            statement.executeUpdate();
            try (var keys = statement.getGeneratedKeys()) {
                assertThat(keys.next()).isTrue();
                return keys.getLong(1);
            }
        }
    }
}

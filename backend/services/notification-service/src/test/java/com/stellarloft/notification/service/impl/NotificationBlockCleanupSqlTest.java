package com.stellarloft.notification.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.notification.client.BlockFeignFacade;
import com.stellarloft.notification.client.UserFacade;
import com.stellarloft.notification.map.NotificationMapper;
import com.stellarloft.notification.service.NotificationPreferenceService;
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
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 拉黑后历史未读社交通知清理的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL} + 真实 MyBatis-Plus Mapper）。
 *
 * <p>重点覆盖 Wrapper 的双向括号分组与豁免类型：Mock 测试无法发现「漏括号导致把第三方通知也标已读」
 * 或「NOT IN 名单漏项导致治理通知被吞」这类线上回归。
 */
class NotificationBlockCleanupSqlTest {

    private DataSource dataSource;
    private SqlSession session;
    private NotificationMapper notificationMapper;
    private NotificationServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:notification_block_sql_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        createSchema();

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        configuration.addMapper(NotificationMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(false);

        notificationMapper = session.getMapper(NotificationMapper.class);
        service = new NotificationServiceImpl(notificationMapper, mock(UserFacade.class),
                mock(BlockFeignFacade.class), mock(NotificationPreferenceService.class));
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.rollback();
            session.close();
        }
    }

    @Test
    void marksOnlyUnreadSocialNotificationsBetweenBlockedPairAsRead() throws Exception {
        insertNotification(1L, 3L, 9L, "LIKE_POST", 0, null);
        insertNotification(2L, 9L, 3L, "COMMENT_POST", 0, null);

        insertNotification(3L, 3L, 9L, "REPORT_RESULT", 0, null);
        insertNotification(4L, 9L, 3L, "REPORT_RESULT", 0, null);
        insertNotification(5L, 3L, 9L, "CONTENT_MODERATED", 0, null);
        insertNotification(6L, 9L, 3L, "CONTENT_MODERATED", 0, null);
        insertNotification(7L, 3L, 9L, "ACCOUNT_PUNISHED", 0, null);
        insertNotification(8L, 9L, 3L, "ACCOUNT_PUNISHED", 0, null);
        insertNotification(9L, 3L, 9L, "BADGE_EARNED", 0, null);
        insertNotification(10L, 9L, 3L, "BADGE_EARNED", 0, null);

        insertNotification(11L, 5L, 9L, "LIKE_POST", 0, null);
        insertNotification(12L, 3L, 5L, "LIKE_POST", 0, null);
        insertNotification(13L, 3L, 9L, "LIKE_POST", 1, "2026-01-01 00:00:00");

        List<Long> recipients = service.onUserBlocked(new UserBlockedEvent(3L, 9L));

        assertThat(recipients).containsExactlyInAnyOrder(3L, 9L);
        assertThat(isReadOf(1L)).isEqualTo(1);
        assertThat(isReadOf(2L)).isEqualTo(1);
        assertThat(readAtOf(1L)).isNotNull();
        assertThat(readAtOf(2L)).isNotNull();

        for (long id = 3L; id <= 12L; id++) {
            assertThat(isReadOf(id)).as("notification %s", id).isZero();
        }
        assertThat(isReadOf(13L)).isEqualTo(1);
        assertThat(readAtOf(13L)).isEqualTo(LocalDateTime.of(2026, 1, 1, 0, 0));
        assertThat(count("SELECT COUNT(*) FROM t_notification")).isEqualTo(13L);
    }

    // ===== 建表与夹具 =====

    private void createSchema() throws Exception {
        execute("CREATE TABLE t_notification ("
                + "id BIGINT PRIMARY KEY,"
                + "recipient_id BIGINT NOT NULL,"
                + "actor_id BIGINT NULL,"
                + "type VARCHAR(24) NOT NULL,"
                + "is_read TINYINT NOT NULL DEFAULT 0,"
                + "read_at TIMESTAMP NULL,"
                + "created_at TIMESTAMP NULL)");
    }

    private void insertNotification(long id, long recipientId, long actorId, String type,
                                    int isRead, String readAt) throws Exception {
        String readAtSql = readAt == null ? "NULL" : "TIMESTAMP '" + readAt + "'";
        execute("INSERT INTO t_notification (id, recipient_id, actor_id, type, is_read, read_at, created_at) "
                + "VALUES (" + id + ", " + recipientId + ", " + actorId + ", '" + type + "', "
                + isRead + ", " + readAtSql + ", TIMESTAMP '2026-01-01 00:00:00')");
    }

    /** 用独立连接执行 DDL / 夹具，避免污染被测事务的可见性 */
    private void execute(String sql) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private int isReadOf(long id) throws Exception {
        try (Statement statement = session.getConnection().createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT is_read FROM t_notification WHERE id = " + id)) {
            assertThat(rows.next()).isTrue();
            return rows.getInt(1);
        }
    }

    private LocalDateTime readAtOf(long id) throws Exception {
        try (Statement statement = session.getConnection().createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT read_at FROM t_notification WHERE id = " + id)) {
            assertThat(rows.next()).isTrue();
            Timestamp readAt = rows.getTimestamp(1);
            return readAt == null ? null : readAt.toLocalDateTime();
        }
    }

    private long count(String sql) throws Exception {
        try (Statement statement = session.getConnection().createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            assertThat(rows.next()).isTrue();
            return rows.getLong(1);
        }
    }
}

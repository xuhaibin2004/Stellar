package com.stellarloft.notification.map;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 账号数据导出（messages 分区）的隔离口径真实 SQL 验证：
 * <ul>
 *   <li>撤回（RECALLED）与管理员删除（DELETED）的消息一律导出空串 content，原文只留库内取证；</li>
 *   <li>本人已单向删除的消息不导出（对方导出不受影响）；</li>
 *   <li>清屏水位以下的老历史不导出（水位按侧独立）。</li>
 * </ul>
 */
class MessageExportMapperSqlTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final long USER_A = 5L;
    private static final long USER_B = 10L;
    private static final long CONVERSATION_ID = 77L;

    /** V46 的 t_message/t_conversation 加列语句逐字副本（与迁移同步；此处只需列存在，与 ServiceImplSqlTest 各自独立） */
    private static final String[] V46_COLUMNS = {
            "ALTER TABLE t_message ADD COLUMN recalled_at DATETIME NULL AFTER read_at",
            "ALTER TABLE t_message ADD COLUMN deleted_by_sender TINYINT NOT NULL DEFAULT 0 AFTER status",
            "ALTER TABLE t_message ADD COLUMN deleted_by_receiver TINYINT NOT NULL DEFAULT 0 AFTER deleted_by_sender",
            "ALTER TABLE t_conversation ADD COLUMN a_hidden TINYINT NOT NULL DEFAULT 0 AFTER b_unread",
            "ALTER TABLE t_conversation ADD COLUMN b_hidden TINYINT NOT NULL DEFAULT 0 AFTER a_hidden",
            "ALTER TABLE t_conversation ADD COLUMN a_cleared_before_id BIGINT NULL AFTER b_hidden",
            "ALTER TABLE t_conversation ADD COLUMN b_cleared_before_id BIGINT NULL AFTER a_cleared_before_id"
    };

    private DataSource dataSource;
    private SqlSession session;
    private MessageExportMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:message_export_sql_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE t_conversation ("
                    + "id BIGINT NOT NULL,"
                    + "user_a_id BIGINT NOT NULL,"
                    + "user_b_id BIGINT NOT NULL,"
                    + "last_message_id BIGINT NULL,"
                    + "last_message_at DATETIME NULL,"
                    + "last_message_preview VARCHAR(120) NOT NULL DEFAULT '',"
                    + "a_unread INT NOT NULL DEFAULT 0,"
                    + "b_unread INT NOT NULL DEFAULT 0,"
                    + "created_at DATETIME NOT NULL,"
                    + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                    + "PRIMARY KEY (id))");
            st.execute("CREATE TABLE t_message ("
                    + "id BIGINT NOT NULL,"
                    + "conversation_id BIGINT NOT NULL,"
                    + "sender_id BIGINT NOT NULL,"
                    + "receiver_id BIGINT NOT NULL,"
                    + "content VARCHAR(1000) NOT NULL,"
                    + "is_read TINYINT NOT NULL DEFAULT 0,"
                    + "read_at DATETIME NULL,"
                    + "status VARCHAR(16) NOT NULL DEFAULT 'NORMAL',"
                    + "created_at DATETIME NOT NULL,"
                    + "PRIMARY KEY (id))");
            for (String sql : V46_COLUMNS) {
                st.execute(sql);
            }
            insertConversation();
            // A 侧清屏水位 = 50：id <= 50 的老消息对 A 永久隐藏（B 无水位不受影响）
            st.execute("UPDATE t_conversation SET a_cleared_before_id = 50 WHERE id = " + CONVERSATION_ID);
            // 40：A 水位之下（A 不导出，B 照常导出）
            insertMessage(40L, "水位下的老消息", "NORMAL", 0, NOW.minusMinutes(10), null, null);
            // 100：正常消息（双方导出原文）
            insertMessage(100L, "正常消息", "NORMAL", 1, NOW.minusMinutes(9), null, null);
            // 101：发送者撤回（双方导出空串）
            insertMessage(101L, "撤回的原文", "RECALLED", 1, NOW.minusMinutes(8), NOW.minusMinutes(7), NOW.minusMinutes(7));
            // 102：管理员删除（双方导出空串）
            insertMessage(102L, "被删的原文", "DELETED", 1, NOW.minusMinutes(6), null, null);
            // 103：B（接收者）单向删除（B 不导出，A 照常导出原文）
            insertMessage(103L, "B 删掉的消息", "NORMAL", 1, NOW.minusMinutes(5), null, null);
            st.execute("UPDATE t_message SET deleted_by_receiver = 1 WHERE id = 103");
            // 104：A（发送者）单向删除（A 不导出，B 照常导出原文）
            insertMessage(104L, "A 删掉的消息", "NORMAL", 1, NOW.minusMinutes(4), null, null);
            st.execute("UPDATE t_message SET deleted_by_sender = 1 WHERE id = 104");
        }

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        configuration.addMapper(MessageExportMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(MessageExportMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void exportForUserAFiltersWatermarkAndOwnDeletedAndMasksRecalledContent() {
        List<Map<String, Object>> rows = mapper.messages(USER_A);

        List<Long> ids = rows.stream()
                .map(row -> ((Number) row.get("message_id")).longValue())
                .collect(Collectors.toList());
        // 水位下的 40 与本人已单向删的 104 不出现
        assertThat(ids).containsExactly(100L, 101L, 102L, 103L);
        assertThat(contentOf(rows, 100L)).isEqualTo("正常消息");
        assertThat(contentOf(rows, 103L)).isEqualTo("B 删掉的消息");
        // 撤回 / 管理员删除的内容一律空串（原文只留库内）
        assertThat(contentOf(rows, 101L)).isEmpty();
        assertThat(contentOf(rows, 102L)).isEmpty();
    }

    @Test
    void exportForUserBFiltersOwnDeletedAndKeepsPeerDeletedContent() {
        List<Map<String, Object>> rows = mapper.messages(USER_B);

        List<Long> ids = rows.stream()
                .map(row -> ((Number) row.get("message_id")).longValue())
                .collect(Collectors.toList());
        // B 无水位（能看到 40），本人已单向删的 103 不出现
        assertThat(ids).containsExactly(40L, 100L, 101L, 102L, 104L);
        assertThat(contentOf(rows, 40L)).isEqualTo("水位下的老消息");
        assertThat(contentOf(rows, 104L)).isEqualTo("A 删掉的消息");
        assertThat(contentOf(rows, 101L)).isEmpty();
    }

    @Test
    void exportCarriesRecalledAtColumnForForensics() {
        Map<String, Object> recalled = mapper.messages(USER_A).stream()
                .filter(row -> ((Number) row.get("message_id")).longValue() == 101L)
                .findFirst()
                .orElseThrow();
        assertThat(recalled.get("status")).isEqualTo("RECALLED");
        assertThat(recalled.get("recalled_at")).isNotNull();
        assertThat(recalled.get("conversation_id")).isEqualTo(CONVERSATION_ID);
    }

    private static String contentOf(List<Map<String, Object>> rows, long messageId) {
        return rows.stream()
                .filter(row -> ((Number) row.get("message_id")).longValue() == messageId)
                .findFirst()
                .map(row -> (String) row.get("content"))
                .orElseThrow();
    }

    private void insertConversation() throws SQLException {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO t_conversation (id, user_a_id, user_b_id, last_message_id, last_message_at, "
                             + "last_message_preview, a_unread, b_unread, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, CONVERSATION_ID);
            ps.setLong(2, USER_A);
            ps.setLong(3, USER_B);
            ps.setLong(4, 104L);
            ps.setObject(5, NOW.minusMinutes(4));
            ps.setString(6, "末条预览");
            ps.setInt(7, 0);
            ps.setInt(8, 0);
            ps.setObject(9, NOW.minusDays(1));
            ps.executeUpdate();
        }
    }

    private void insertMessage(long id, String content, String status, int isRead, LocalDateTime createdAt,
                               LocalDateTime readAt, LocalDateTime recalledAt) throws SQLException {
        String sql = "INSERT INTO t_message (id, conversation_id, sender_id, receiver_id, content, is_read, "
                + "read_at, status, created_at, recalled_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.setLong(2, CONVERSATION_ID);
            ps.setLong(3, USER_A);
            ps.setLong(4, USER_B);
            ps.setString(5, content);
            ps.setInt(6, isRead);
            ps.setObject(7, readAt);
            ps.setString(8, status);
            ps.setObject(9, createdAt);
            ps.setObject(10, recalledAt);
            ps.executeUpdate();
        }
    }
}

package com.stellarloft.notification.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.stellarloft.identity.api.BlockFacade;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.notification.client.UserFacade;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.notification.domain.service.SensitiveContentGuard;
import com.stellarloft.notification.map.ConversationMapper;
import com.stellarloft.notification.map.MessageMapper;
import com.stellarloft.notification.service.ConversationDetail;
import com.stellarloft.notification.service.MessageService;
import com.stellarloft.notification.support.MessageRateLimiter;
import com.stellarloft.notification.vo.ConversationItem;
import com.stellarloft.notification.vo.MessageView;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 撤回 / 单向删除 / 隐藏会话的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL} + 真实 Mapper）。
 *
 * <p>为什么不能只靠 Mockito：未读不变量（{@code a_unread/b_unread == COUNT(is_read=0)}）由
 * {@code markRecalled} 的 IF 条件更新、{@code decrementUnread} 的 GREATEST 钳制与
 * {@code updateLastMessageIfNewer} 的原子复位共同维持，锁序与守卫条件全在 SQL 层——
 * Mock 全绿而 SQL 漏写守卫就是脏数据事故。
 *
 * <p>本测试按 V8 建表后<b>逐字执行 V46__user_message_recall_delete_hide.sql 的全部语句</b>：
 * 兼做迁移 DDL 在 H2 MODE=MySQL 下的语法回归。迁移 SQL 改动时必须同步更新 {@link #V46_STATEMENTS}。
 */
class MessageServiceImplSqlTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);
    private static final long USER_A = 5L;
    private static final long USER_B = 10L;
    private static final long CONVERSATION_ID = 77L;

    /** V46__user_message_recall_delete_hide.sql 的逐字副本（去掉注释与分号） */
    private static final String[] V46_STATEMENTS = {
            "ALTER TABLE t_message ADD COLUMN recalled_at DATETIME NULL COMMENT '发送者撤回时间' AFTER read_at",
            "ALTER TABLE t_message ADD COLUMN deleted_by_sender TINYINT NOT NULL DEFAULT 0 COMMENT '发送者单向删除：0 否 / 1 是' AFTER status",
            "ALTER TABLE t_message ADD COLUMN deleted_by_receiver TINYINT NOT NULL DEFAULT 0 COMMENT '接收者单向删除：0 否 / 1 是' AFTER deleted_by_sender",
            "ALTER TABLE t_message MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL / RECALLED（发送者撤回） / DELETED（管理员删除）'",
            "ALTER TABLE t_conversation ADD COLUMN a_hidden TINYINT NOT NULL DEFAULT 0 COMMENT 'A 侧隐藏会话：0 否 / 1 是' AFTER b_unread",
            "ALTER TABLE t_conversation ADD COLUMN b_hidden TINYINT NOT NULL DEFAULT 0 COMMENT 'B 侧隐藏会话：0 否 / 1 是' AFTER a_hidden",
            "ALTER TABLE t_conversation ADD COLUMN a_cleared_before_id BIGINT NULL COMMENT 'A 侧清屏水位（<= 该 ID 的消息对 A 不可见）' AFTER b_hidden",
            "ALTER TABLE t_conversation ADD COLUMN b_cleared_before_id BIGINT NULL COMMENT 'B 侧清屏水位（<= 该 ID 的消息对 B 不可见）' AFTER a_cleared_before_id",
            "ALTER TABLE t_conversation ADD COLUMN last_message_sender_id BIGINT NULL COMMENT '最后一条共享消息的发送者 ID' AFTER last_message_preview",
            "ALTER TABLE t_conversation ADD COLUMN last_message_status VARCHAR(16) NULL COMMENT '最后一条共享消息状态：NORMAL / RECALLED / DELETED' AFTER last_message_sender_id",
            "ALTER TABLE t_conversation ADD COLUMN a_override_last_message_id BIGINT NULL COMMENT 'A 侧局部覆写末条消息 ID（0 表示 A 侧无可见消息）' AFTER last_message_status",
            "ALTER TABLE t_conversation ADD COLUMN a_override_last_message_at DATETIME NULL COMMENT 'A 侧局部覆写末条时间（用于排序回退）' AFTER a_override_last_message_id",
            "ALTER TABLE t_conversation ADD COLUMN a_override_last_message_preview VARCHAR(120) NULL COMMENT 'A 侧局部覆写末条预览' AFTER a_override_last_message_at",
            "ALTER TABLE t_conversation ADD COLUMN b_override_last_message_id BIGINT NULL COMMENT 'B 侧局部覆写末条消息 ID（0 表示 B 侧无可见消息）' AFTER a_override_last_message_preview",
            "ALTER TABLE t_conversation ADD COLUMN b_override_last_message_at DATETIME NULL COMMENT 'B 侧局部覆写末条时间' AFTER b_override_last_message_id",
            "ALTER TABLE t_conversation ADD COLUMN b_override_last_message_preview VARCHAR(120) NULL COMMENT 'B 侧局部覆写末条预览' AFTER b_override_last_message_at",
            "ALTER TABLE t_conversation ADD INDEX idx_a_visible_time (user_a_id, a_hidden, last_message_at, id)",
            "ALTER TABLE t_conversation ADD INDEX idx_b_visible_time (user_b_id, b_hidden, last_message_at, id)"
    };

    private DataSource dataSource;
    private SqlSession session;
    private MessageService service;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:message_sql_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            // 按 V8 建表（不含 V46 新列）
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
                    + "PRIMARY KEY (id),"
                    + "CONSTRAINT uk_pair UNIQUE (user_a_id, user_b_id),"
                    + "KEY idx_a_time (user_a_id, last_message_at),"
                    + "KEY idx_b_time (user_b_id, last_message_at))");
            st.execute("CREATE TABLE t_message ("
                    + "id BIGINT NOT NULL,"
                    + "conversation_id BIGINT NOT NULL,"
                    + "sender_id BIGINT NOT NULL,"
                    + "receiver_id BIGINT NOT NULL,"
                    + "content VARCHAR(1000) NOT NULL,"
                    + "is_read TINYINT NOT NULL DEFAULT 0,"
                    + "read_at DATETIME NULL,"
                    + "status VARCHAR(16) NOT NULL DEFAULT 'NORMAL',"
                    + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                    + "PRIMARY KEY (id),"
                    + "KEY idx_conversation_id (conversation_id, id),"
                    + "KEY idx_receiver_read (receiver_id, is_read))");
            // 逐字执行 V46（兼做迁移 H2 语法回归）
            for (String sql : V46_STATEMENTS) {
                st.execute(sql);
            }
        }

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        // 手工装配（非 Spring 容器）必须显式补上雪花 ID 生成器（send 全链要用）
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        configuration.addMapper(ConversationMapper.class);
        configuration.addMapper(MessageMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.requireActiveUser(any()))
                .thenAnswer(inv -> new UserBrief(inv.getArgument(0), "u", "U", null, "USER"));
        when(userFacade.findBriefs(any())).thenAnswer(inv -> {
            Collection<Long> ids = inv.getArgument(0);
            Map<Long, UserBrief> briefs = new HashMap<>();
            ids.forEach(id -> briefs.put(id, new UserBrief(id, "u" + id, "U" + id, null, "USER")));
            return briefs;
        });
        BlockFacade blockFacade = mock(BlockFacade.class);
        when(blockFacade.findBlockedPairs(any())).thenReturn(Set.of());

        service = new MessageServiceImpl(session.getMapper(ConversationMapper.class),
                session.getMapper(MessageMapper.class), userFacade, blockFacade,
                mock(SensitiveContentGuard.class), mock(MessageRateLimiter.class),
                mock(ApplicationEventPublisher.class), new TransactionTemplate(txManager),
                Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void recallUnreadMessageUpdatesRowUnreadAndSharedPreview() throws Exception {
        insertConversation(CONVERSATION_ID, USER_A, USER_B, 101L, NOW.minusMinutes(1), "秘密消息", 0, 1);
        insertMessage(CONVERSATION_ID, 100L, "第一条", 1, NOW.minusMinutes(5).withNano(0), null, NOW.minusMinutes(5).withNano(0));
        insertMessage(CONVERSATION_ID, 101L, "秘密消息", 0, null, null, NOW.minusSeconds(30));

        MessageView view = service.recall(USER_A, 101L);

        // 返回视图：RECALLED 双向生效，content 置空
        assertThat(view.isRecalled()).isTrue();
        assertThat(view.content()).isEmpty();
        assertThat(view.status()).isEqualTo("RECALLED");

        Map<String, Object> row = queryRow("SELECT * FROM t_message WHERE id = 101");
        assertThat(row.get("status")).isEqualTo("RECALLED");
        assertThat(time(row.get("recalled_at"))).isEqualTo(NOW);
        // 原未读消息被撤回：同步置已读（read_at = 撤回时刻）
        assertThat(row.get("is_read")).isEqualTo(1);
        assertThat(time(row.get("read_at"))).isEqualTo(NOW);
        // 未读不变量：计数器同步扣减
        Map<String, Object> conv = queryRow("SELECT * FROM t_conversation WHERE id = " + CONVERSATION_ID);
        assertThat(conv.get("b_unread")).isEqualTo(0);
        assertThat(conv.get("last_message_id")).isEqualTo(101L);
        assertThat(conv.get("last_message_preview")).isEqualTo("该消息已撤回");
        assertThat(conv.get("last_message_status")).isEqualTo("RECALLED");
        // 原文只留库内供审计，不改写 content
        assertThat(row.get("content")).isEqualTo("秘密消息");
    }

    @Test
    void recallReadMessageKeepsOriginalReadAt() throws Exception {
        LocalDateTime readAt = NOW.minusSeconds(20);
        insertConversation(CONVERSATION_ID, USER_A, USER_B, 101L, NOW.minusMinutes(1), "已读消息", 0, 0);
        insertMessage(CONVERSATION_ID, 101L, "已读消息", 1, readAt, null, NOW.minusSeconds(60));

        service.recall(USER_A, 101L);

        Map<String, Object> row = queryRow("SELECT * FROM t_message WHERE id = 101");
        assertThat(row.get("status")).isEqualTo("RECALLED");
        assertThat(row.get("is_read")).isEqualTo(1);
        // 已读消息撤回：read_at 保留原值，不被撤回时刻覆盖
        assertThat(time(row.get("read_at"))).isEqualTo(readAt);
        assertThat(queryRow("SELECT * FROM t_conversation WHERE id = " + CONVERSATION_ID).get("b_unread"))
                .isEqualTo(0);
    }

    @Test
    void recallOfNonLastMessageLeavesSharedPreviewAlone() throws Exception {
        insertConversation(CONVERSATION_ID, USER_A, USER_B, 102L, NOW.minusSeconds(10), "末条预览", 0, 0);
        insertMessage(CONVERSATION_ID, 101L, "早一点的", 1, NOW.minusSeconds(20), null, NOW.minusSeconds(60));
        insertMessage(CONVERSATION_ID, 102L, "最新一条", 1, NOW.minusSeconds(5), null, NOW.minusSeconds(10));

        service.recall(USER_A, 101L);

        Map<String, Object> conv = queryRow("SELECT * FROM t_conversation WHERE id = " + CONVERSATION_ID);
        // 非末条撤回：共享预览/末条指针完全不动
        assertThat(conv.get("last_message_id")).isEqualTo(102L);
        assertThat(conv.get("last_message_preview")).isEqualTo("末条预览");
        assertThat(conv.get("last_message_status")).isNull();
    }

    @Test
    void deleteForUserIsOneWayAndPeerViewUntouched() throws Exception {
        insertConversation(CONVERSATION_ID, USER_A, USER_B, 101L, NOW.minusMinutes(1), "末条内容", 0, 1);
        insertMessage(CONVERSATION_ID, 100L, "第一条", 1, NOW.minusMinutes(5).withNano(0), null, NOW.minusMinutes(5).withNano(0));
        insertMessage(CONVERSATION_ID, 101L, "末条内容", 0, null, null, NOW.minusSeconds(30));

        service.deleteForUser(USER_B, 101L);

        Map<String, Object> row = queryRow("SELECT * FROM t_message WHERE id = 101");
        // 单向删除：只置本侧标记，status/content/对方标记零改动
        assertThat(row.get("deleted_by_receiver")).isEqualTo(1);
        assertThat(row.get("deleted_by_sender")).isEqualTo(0);
        assertThat(row.get("status")).isEqualTo("NORMAL");
        assertThat(row.get("content")).isEqualTo("末条内容");
        // 本人未读消息被删：标已读 + 计数扣减（未读不变量维持）
        assertThat(row.get("is_read")).isEqualTo(1);
        Map<String, Object> conv = queryRow("SELECT * FROM t_conversation WHERE id = " + CONVERSATION_ID);
        assertThat(conv.get("b_unread")).isEqualTo(0);
        assertThat(conv.get("a_unread")).isEqualTo(0);
        // 己方覆写末条回退到上一条可见消息；对方共享口径与覆写列零改动
        assertThat(conv.get("b_override_last_message_id")).isEqualTo(100L);
        assertThat(conv.get("b_override_last_message_preview")).isEqualTo("第一条");
        assertThat(time(conv.get("b_override_last_message_at"))).isEqualTo(NOW.minusMinutes(5).withNano(0));
        assertThat(conv.get("a_override_last_message_id")).isNull();
        assertThat(conv.get("last_message_id")).isEqualTo(101L);
        assertThat(conv.get("last_message_preview")).isEqualTo("末条内容");

        // A 视角：消息仍在（单向删除对对方完全无感知）
        ConversationDetail detailForA = service.getConversation(USER_A, CONVERSATION_ID, null, 50);
        assertThat(detailForA.messages()).extracting(MessageView::id).containsExactly(101L, 100L);
        assertThat(detailForA.messages().get(0).content()).isEqualTo("末条内容");
        assertThat(detailForA.conversation().lastMessagePreview()).isEqualTo("末条内容");
        // B 视角：被删消息消失，仅剩上一条
        ConversationDetail detailForB = service.getConversation(USER_B, CONVERSATION_ID, null, 50);
        assertThat(detailForB.messages()).extracting(MessageView::id).containsExactly(100L);
        // 会话列表：B 的末条摘要回退到覆写列，A 仍用共享口径
        PageResult<ConversationItem> listForA = service.listConversations(USER_A, 1, 50);
        assertThat(listForA.list().get(0).lastMessagePreview()).isEqualTo("末条内容");
        PageResult<ConversationItem> listForB = service.listConversations(USER_B, 1, 50);
        assertThat(listForB.list().get(0).lastMessagePreview()).isEqualTo("第一条");
        assertThat(listForB.list().get(0).lastMessageStatus()).isNull();
    }

    @Test
    void hideConversationClearsHistoryAndResurfacesOnNewMessage() throws Exception {
        insertConversation(CONVERSATION_ID, USER_A, USER_B, 101L, NOW.minusMinutes(1), "末条内容", 0, 1);
        insertMessage(CONVERSATION_ID, 100L, "第一条", 1, NOW.minusMinutes(5).withNano(0), null, NOW.minusMinutes(5).withNano(0));
        insertMessage(CONVERSATION_ID, 101L, "末条内容", 0, null, null, NOW.minusSeconds(30));

        service.hideConversation(USER_B, CONVERSATION_ID, true);

        Map<String, Object> conv = queryRow("SELECT * FROM t_conversation WHERE id = " + CONVERSATION_ID);
        // 隐藏 + 清屏：本侧 hidden=1、未读清零、水位推进到当前末条、覆写为「无可见消息」
        assertThat(conv.get("b_hidden")).isEqualTo(1);
        assertThat(conv.get("a_hidden")).isEqualTo(0);
        assertThat(conv.get("b_unread")).isEqualTo(0);
        assertThat(conv.get("b_cleared_before_id")).isEqualTo(101L);
        assertThat(conv.get("b_override_last_message_id")).isEqualTo(0L);
        assertThat(conv.get("b_override_last_message_preview")).isEqualTo("");
        // 清屏把本会话我方未读消息一并标已读（V8 未读不变量）
        assertThat(queryRow("SELECT COUNT(*) AS c FROM t_message WHERE is_read = 0").get("c")).isEqualTo(0L);
        // B 的列表不再出现该会话；A 全程无感知
        assertThat(service.listConversations(USER_B, 1, 50).total()).isZero();
        assertThat(service.listConversations(USER_A, 1, 50).total()).isEqualTo(1);

        // 对方发新消息：hidden 自动归 0、覆写复位，但清屏水位保留（老历史不回潮）
        MessageView sent = service.send(USER_A, CONVERSATION_ID, "新消息来了");
        assertThat(sent.status()).isEqualTo("NORMAL");

        conv = queryRow("SELECT * FROM t_conversation WHERE id = " + CONVERSATION_ID);
        assertThat(conv.get("a_hidden")).isEqualTo(0);
        assertThat(conv.get("b_hidden")).isEqualTo(0);
        assertThat(conv.get("a_override_last_message_id")).isNull();
        assertThat(conv.get("b_override_last_message_id")).isNull();
        // 水位不回退：老消息（id <= 101）对 B 仍不可见
        assertThat(conv.get("b_cleared_before_id")).isEqualTo(101L);
        assertThat(conv.get("last_message_id")).isEqualTo(sent.id());
        assertThat(conv.get("last_message_status")).isEqualTo("NORMAL");
        assertThat(conv.get("last_message_sender_id")).isEqualTo(USER_A);
        assertThat(conv.get("b_unread")).isEqualTo(1);

        // B 的会话重新浮出，消息列表只有新消息；A 看到全部三条
        PageResult<ConversationItem> listForB = service.listConversations(USER_B, 1, 50);
        assertThat(listForB.total()).isEqualTo(1);
        assertThat(listForB.list().get(0).lastMessagePreview()).isEqualTo("新消息来了");
        ConversationDetail detailForB = service.getConversation(USER_B, CONVERSATION_ID, null, 50);
        assertThat(detailForB.messages()).extracting(MessageView::id).containsExactly(sent.id());
        ConversationDetail detailForA = service.getConversation(USER_A, CONVERSATION_ID, null, 50);
        assertThat(detailForA.messages()).hasSize(3);
    }

    @Test
    void listVisibleConversationsOrdersByMyEffectiveTimeAndExcludesHidden() throws Exception {
        // conv 201：peer 5，共享末条 NOW-5m
        insertConversation(201L, USER_A, USER_B, 2010L, NOW.minusMinutes(5), "较旧会话", 0, 0);
        insertMessage(201L, 2010L, "较旧会话", 1, NOW.minusMinutes(5).withNano(0), null, NOW.minusMinutes(5).withNano(0));
        // conv 202：user 10 是 A 侧，peer 6；共享末条 NOW-9m 但 A 覆写末条时间为 NOW-1m（应排最前）
        insertConversation(202L, USER_B, 6L, 2020L, NOW.minusMinutes(9), "覆写排序", 0, 0);
        insertMessage(202L, 2020L, "覆写排序", 1, NOW.minusMinutes(9).withNano(0), null, NOW.minusMinutes(9).withNano(0));
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE t_conversation SET a_override_last_message_id = 2020, "
                             + "a_override_last_message_at = ?, a_override_last_message_preview = '覆写后的摘要' "
                             + "WHERE id = 202")) {
            ps.setObject(1, NOW.minusMinutes(1));
            ps.executeUpdate();
        }
        // conv 203：peer 7，B 侧已隐藏 → 从 B 的列表排除
        insertConversation(203L, 7L, USER_B, 2030L, NOW.minusMinutes(2), "隐藏会话", 0, 0);
        insertMessage(203L, 2030L, "隐藏会话", 1, NOW.minusMinutes(2).withNano(0), null, NOW.minusMinutes(2).withNano(0));
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("UPDATE t_conversation SET b_hidden = 1 WHERE id = 203");
        }

        PageResult<ConversationItem> list = service.listConversations(USER_B, 1, 10);
        assertThat(list.total()).isEqualTo(2);
        assertThat(list.list()).extracting(ConversationItem::id).containsExactly(202L, 201L);
        // 覆写视图下 lastMessageSenderId/Status 未落覆写列 → null，预览用覆写列
        assertThat(list.list().get(0).lastMessagePreview()).isEqualTo("覆写后的摘要");
        assertThat(list.list().get(0).lastMessageSenderId()).isNull();

        // 分页：第二页只剩一条
        PageResult<ConversationItem> page2 = service.listConversations(USER_B, 2, 1);
        assertThat(page2.total()).isEqualTo(2);
        assertThat(page2.list()).extracting(ConversationItem::id).containsExactly(201L);
    }

    @Test
    void countVisibleConversationsMatchesList() throws Exception {
        insertConversation(201L, USER_A, USER_B, 2010L, NOW.minusMinutes(5), "a", 0, 0);
        insertConversation(203L, 7L, USER_B, 2030L, NOW.minusMinutes(2), "b", 0, 0);
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            st.execute("UPDATE t_conversation SET b_hidden = 1 WHERE id = 203");
        }
        assertThat(service.listConversations(USER_B, 1, 50).total()).isEqualTo(1);
    }

    // ===== 夹具与查询辅助 =====

    private void insertConversation(long id, long userAId, long userBId, Long lastMessageId,
                                    LocalDateTime lastMessageAt, String preview,
                                    int aUnread, int bUnread) throws SQLException {
        String sql = "INSERT INTO t_conversation (id, user_a_id, user_b_id, last_message_id, "
                + "last_message_at, last_message_preview, a_unread, b_unread, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.setLong(2, userAId);
            ps.setLong(3, userBId);
            if (lastMessageId == null) {
                ps.setNull(4, java.sql.Types.BIGINT);
            } else {
                ps.setLong(4, lastMessageId);
            }
            ps.setObject(5, lastMessageAt);
            ps.setString(6, preview);
            ps.setInt(7, aUnread);
            ps.setInt(8, bUnread);
            ps.setObject(9, NOW.minusDays(1));
            ps.executeUpdate();
        }
    }

    private void insertMessage(long conversationId, long id, String content, int isRead, LocalDateTime readAt,
                               String status, LocalDateTime createdAt) throws SQLException {
        String sql = "INSERT INTO t_message (id, conversation_id, sender_id, receiver_id, content, "
                + "is_read, read_at, status, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.setLong(2, conversationId);
            ps.setLong(3, USER_A);
            ps.setLong(4, USER_B);
            ps.setString(5, content);
            ps.setInt(6, isRead);
            if (readAt == null) {
                ps.setNull(7, java.sql.Types.TIMESTAMP);
            } else {
                ps.setObject(7, readAt);
            }
            ps.setString(8, status == null ? "NORMAL" : status);
            ps.setObject(9, createdAt);
            ps.executeUpdate();
        }
    }

    private Map<String, Object> queryRow(String sql) throws SQLException {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            assertThat(rs.next()).as("查询应返回一行: " + sql).isTrue();
            int columnCount = rs.getMetaData().getColumnCount();
            Map<String, Object> row = new HashMap<>();
            for (int i = 1; i <= columnCount; i++) {
                row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
            }
            return row;
        }
    }

    private static LocalDateTime time(Object value) {
        return ((Timestamp) value).toLocalDateTime();
    }
}

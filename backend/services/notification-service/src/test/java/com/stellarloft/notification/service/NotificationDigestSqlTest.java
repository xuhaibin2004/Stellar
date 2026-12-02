package com.stellarloft.notification.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.stellarloft.notification.converter.NotificationDigestConverter;
import com.stellarloft.notification.domain.service.DigestAggregator;
import com.stellarloft.notification.domain.service.DigestGroup;
import com.stellarloft.notification.domain.service.DigestGroupKey;
import com.stellarloft.notification.entity.NotificationDigestItem;
import com.stellarloft.notification.map.NotificationDigestItemMapper;
import com.stellarloft.notification.map.NotificationDigestMapper;
import com.stellarloft.notification.support.DigestGroupRow;
import com.stellarloft.notification.vo.NotificationDigestItemResponse;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 摘要聚合 → 快照落库 → targetPath 的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL} + 真实 MyBatis-Plus Mapper）。
 *
 * <p>重点覆盖 Mock 测试无法发现的回归：{@code aggregateGroups} 窗口函数在 MySQL 方言下
 * {@code answer_comment_id} / {@code question_comment_id} 的列投影映射、
 * 明细表的 underscore→camelCase 回读、以及 {@code deleteByDigestIds} 的删除边界。
 */
class NotificationDigestSqlTest {

    private static final LocalDateTime WINDOW_START = LocalDateTime.of(2026, 11, 26, 0, 0);
    private static final LocalDateTime WINDOW_END = LocalDateTime.of(2026, 11, 27, 0, 0);

    private DataSource dataSource;
    private SqlSession session;
    private NotificationDigestMapper digestMapper;
    private NotificationDigestItemMapper itemMapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:notification_digest_sql_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        createSchema();

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        configuration.addMapper(NotificationDigestMapper.class);
        configuration.addMapper(NotificationDigestItemMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(false);

        digestMapper = session.getMapper(NotificationDigestMapper.class);
        itemMapper = session.getMapper(NotificationDigestItemMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.rollback();
            session.close();
        }
    }

    @Test
    void aggregateGroupsFlowsCommentIdsThroughRealSqlIntoSnapshotAndTargetPath() throws Exception {
        // 同一窗口：ANSWER_COMMENT(09:05) 最新 → COMMENT 组样本；DIGEST 必须被聚合排除
        insertNotification(1L, 3L, "COMMENT_POST", "2026-11-26 09:00:00", "帖子评论内容",
                88L, 99L, null, null, null, null);
        insertNotification(2L, 3L, "ANSWER_COMMENT", "2026-11-26 09:05:00", "回答评论内容",
                null, null, 22L, 33L, 44L, null);
        insertNotification(3L, 3L, "COMMENT_QUESTION", "2026-11-26 09:03:00", "问题评论内容",
                null, null, 22L, null, null, 55L);
        insertNotification(4L, 3L, "VOTE_QUESTION_COMMENT", "2026-11-26 09:10:00", "赞了你的问题评论",
                null, null, 22L, null, null, 66L);
        insertNotification(5L, 3L, "MENTION", "2026-11-26 09:12:00", "在回答评论中提到了你",
                null, null, 22L, 33L, 44L, null);
        insertNotification(6L, 3L, "DIGEST", "2026-11-26 09:15:00", "摘要占位",
                null, null, null, null, null, null);

        List<DigestGroupRow> rows = digestMapper.aggregateGroups(3L, WINDOW_START, WINDOW_END);

        assertThat(rows).extracting(DigestGroupRow::getType)
                .containsExactlyInAnyOrder("COMMENT_POST", "ANSWER_COMMENT", "COMMENT_QUESTION",
                        "VOTE_QUESTION_COMMENT", "MENTION");

        List<DigestGroup> groups = DigestAggregator.merge(rows);
        DigestGroup commentGroup = groupOf(groups, DigestGroupKey.COMMENT);
        assertThat(commentGroup.itemCount()).isEqualTo(3);
        assertThat(commentGroup.sampleContent()).isEqualTo("回答评论内容");
        assertThat(commentGroup.questionId()).isEqualTo(22L);
        assertThat(commentGroup.answerId()).isEqualTo(33L);
        assertThat(commentGroup.answerCommentId()).isEqualTo(44L);
        assertThat(commentGroup.questionCommentId()).isNull();

        // 真实落库 + 回读：列映射（下划线转驼峰）把 answer_comment_id 带进快照与 targetPath
        NotificationDigestItemResponse commentResponse =
                NotificationDigestConverter.toItem(persistSample(commentGroup));
        assertThat(commentResponse.answerCommentId()).isEqualTo(44L);
        assertThat(commentResponse.questionCommentId()).isNull();
        assertThat(commentResponse.targetPath()).isEqualTo("/questions/22?answerComment=44#answer-33");

        NotificationDigestItemResponse mentionResponse =
                NotificationDigestConverter.toItem(persistSample(groupOf(groups, DigestGroupKey.MENTION)));
        assertThat(mentionResponse.targetPath()).isEqualTo("/questions/22?answerComment=44#answer-33");

        NotificationDigestItemResponse interactionResponse =
                NotificationDigestConverter.toItem(persistSample(groupOf(groups, DigestGroupKey.INTERACTION)));
        assertThat(interactionResponse.targetPath()).isEqualTo("/questions/22?questionComment=66");
    }

    @Test
    void questionCommentSampleNeverCarriesAnswerAnchor() throws Exception {
        insertNotification(11L, 4L, "COMMENT_POST", "2026-11-26 10:00:00", "帖子评论",
                null, null, null, null, null, null);
        // 问题评论行同时带 answerId：questionComment 定位必须优先于 #answer- 锚点
        insertNotification(12L, 4L, "COMMENT_QUESTION", "2026-11-26 10:05:00", "最新问题评论",
                null, null, 77L, 88L, null, 555L);

        List<DigestGroup> groups = DigestAggregator.merge(
                digestMapper.aggregateGroups(4L, WINDOW_START, WINDOW_END));
        DigestGroup commentGroup = groupOf(groups, DigestGroupKey.COMMENT);
        assertThat(commentGroup.itemCount()).isEqualTo(2);
        assertThat(commentGroup.sampleContent()).isEqualTo("最新问题评论");

        NotificationDigestItemResponse response = NotificationDigestConverter.toItem(persistSample(commentGroup));
        assertThat(response.questionCommentId()).isEqualTo(555L);
        assertThat(response.targetPath())
                .isEqualTo("/questions/77?questionComment=555")
                .doesNotContain("#answer-");
    }

    @Test
    void deleteByDigestIdsRemovesOnlyTargetDigestItems() throws Exception {
        persistItem(100L, DigestGroupKey.COMMENT, 44L, null);
        persistItem(100L, DigestGroupKey.INTERACTION, null, 66L);
        persistItem(200L, DigestGroupKey.MENTION, 44L, null);

        int deleted = itemMapper.deleteByDigestIds(List.of(100L));

        assertThat(deleted).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM t_notification_digest_item WHERE digest_id = 100")).isZero();
        assertThat(count("SELECT COUNT(*) FROM t_notification_digest_item WHERE digest_id = 200")).isEqualTo(1);
    }

    // ===== 建表与夹具 =====

    private void createSchema() throws Exception {
        execute("CREATE TABLE t_notification ("
                + "id BIGINT PRIMARY KEY,"
                + "recipient_id BIGINT NOT NULL,"
                + "actor_id BIGINT NULL,"
                + "type VARCHAR(24) NOT NULL,"
                + "is_read TINYINT NOT NULL DEFAULT 0,"
                + "content VARCHAR(500) NULL,"
                + "post_id BIGINT NULL,"
                + "comment_id BIGINT NULL,"
                + "question_id BIGINT NULL,"
                + "answer_id BIGINT NULL,"
                + "answer_comment_id BIGINT NULL,"
                + "question_comment_id BIGINT NULL,"
                + "digest_id BIGINT NULL,"
                + "read_at TIMESTAMP NULL,"
                + "created_at TIMESTAMP NULL)");
        execute("CREATE TABLE t_notification_digest_item ("
                + "id BIGINT PRIMARY KEY,"
                + "digest_id BIGINT NULL,"
                + "group_key VARCHAR(24) NULL,"
                + "item_count INT NULL,"
                + "actor_id BIGINT NULL,"
                + "sample_content VARCHAR(500) NULL,"
                + "post_id BIGINT NULL,"
                + "comment_id BIGINT NULL,"
                + "question_id BIGINT NULL,"
                + "answer_id BIGINT NULL,"
                + "answer_comment_id BIGINT NULL,"
                + "question_comment_id BIGINT NULL,"
                + "latest_at TIMESTAMP NULL,"
                + "created_at TIMESTAMP NULL)");
    }

    private void insertNotification(long id, long recipientId, String type, String createdAt, String content,
                                    Long postId, Long commentId, Long questionId, Long answerId,
                                    Long answerCommentId, Long questionCommentId) throws Exception {
        execute("INSERT INTO t_notification (id, recipient_id, actor_id, type, is_read, content, post_id, "
                + "comment_id, question_id, answer_id, answer_comment_id, question_comment_id, created_at) VALUES ("
                + id + ", " + recipientId + ", 9, '" + type + "', 0, '" + content + "', "
                + idOrNull(postId) + ", " + idOrNull(commentId) + ", " + idOrNull(questionId) + ", "
                + idOrNull(answerId) + ", " + idOrNull(answerCommentId) + ", " + idOrNull(questionCommentId)
                + ", TIMESTAMP '" + createdAt + "')");
    }

    /** 镜像 NotificationDigestServiceImpl 的落库口径：分组样本 → t_notification_digest_item 一行 */
    private NotificationDigestItem persistSample(DigestGroup group) {
        NotificationDigestItem item = new NotificationDigestItem();
        item.setDigestId(100L);
        item.setGroupKey(group.groupKey().name());
        item.setItemCount(group.itemCount());
        item.setActorId(group.actorId());
        item.setSampleContent(group.sampleContent());
        item.setPostId(group.postId());
        item.setCommentId(group.commentId());
        item.setQuestionId(group.questionId());
        item.setAnswerId(group.answerId());
        item.setAnswerCommentId(group.answerCommentId());
        item.setQuestionCommentId(group.questionCommentId());
        item.setLatestAt(group.latestAt());
        item.setCreatedAt(LocalDateTime.of(2026, 11, 26, 10, 0));
        assertThat(itemMapper.insert(item)).isEqualTo(1);
        return itemMapper.selectById(item.getId());
    }

    private void persistItem(long digestId, DigestGroupKey key, Long answerCommentId, Long questionCommentId) {
        NotificationDigestItem item = new NotificationDigestItem();
        item.setDigestId(digestId);
        item.setGroupKey(key.name());
        item.setItemCount(1);
        item.setSampleContent("样本");
        item.setAnswerCommentId(answerCommentId);
        item.setQuestionCommentId(questionCommentId);
        assertThat(itemMapper.insert(item)).isEqualTo(1);
    }

    private static DigestGroup groupOf(List<DigestGroup> groups, DigestGroupKey key) {
        return groups.stream().filter(g -> g.groupKey() == key).findFirst().orElseThrow();
    }

    private static String idOrNull(Long id) {
        return id == null ? "NULL" : id.toString();
    }

    /** 用独立连接执行 DDL / 夹具，避免污染被测事务的可见性 */
    private void execute(String sql) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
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

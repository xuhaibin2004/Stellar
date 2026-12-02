package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.cache.BlockCache;
import com.stellarloft.identity.entity.UserFollow;
import com.stellarloft.identity.map.UserBlockMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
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

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

/**
 * 拉黑自动双向取关的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL} + 真实 MyBatis-Plus Mapper）。
 *
 * <p>为什么不能只靠 Mockito：{@code removeMutualFollows} 的正确性一半在 Java 编排、另一半在两条
 * SQL 的语义上——{@code selectPairForUpdate} 的「两个方向 + 当前读」与 {@code delete} 的
 * 「两组 AND 各自成括号再 OR」。Wrapper 拼串写错时 Mock 测试全绿而线上会误删关注行。
 *
 * <p>这里直接装配 {@code MybatisConfiguration} + H2 数据源，走真实的 Mapper 代理执行；
 * 事务用 {@code openSession(false)}（{@code FOR UPDATE} 在自动提交下不成立），断言复用同一连接，
 * 因此能看到本事务内未提交的写入。
 */
class BlockServiceImplSqlTest {

    private DataSource dataSource;
    private SqlSession session;
    private UserFollowMapper userFollowMapper;
    private UserSnapshotCache snapshotCache;
    private BlockCache blockCache;
    private BlockServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:block_sql_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        createSchema();

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        // 手工装配（非 Spring 容器）必须显式补上雪花 ID 生成器，否则 @TableId 默认 ASSIGN_ID 会在
        // insert 时 NPE；这一步必须早于 addMapper——TableInfo 在解析 Mapper 时就捕获了生成器。
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        configuration.addMapper(UserFollowMapper.class);
        configuration.addMapper(UserBlockMapper.class);
        configuration.addMapper(UserMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(false);

        userFollowMapper = session.getMapper(UserFollowMapper.class);
        snapshotCache = mock(UserSnapshotCache.class);
        blockCache = mock(BlockCache.class);
        service = new BlockServiceImpl(session.getMapper(UserBlockMapper.class), userFollowMapper,
                session.getMapper(UserMapper.class), snapshotCache, blockCache, mock(BlockPrimaryReader.class),
                mock(ApplicationEventPublisher.class));
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.rollback();
            session.close();
        }
    }

    @Test
    void selectPairForUpdateReturnsBothDirectionsAndIgnoresUnrelatedRows() throws Exception {
        insertFollow(1L, 9L, 3L);
        insertFollow(2L, 3L, 9L);
        // 与本次取关无关的关注关系：不能被误读，也不能被误删
        insertFollow(3L, 9L, 5L);
        insertFollow(4L, 5L, 9L);

        List<UserFollow> rows = userFollowMapper.selectPairForUpdate(9L, 3L);

        assertThat(rows)
                .extracting(UserFollow::getFollowerId, UserFollow::getFolloweeId)
                .containsExactlyInAnyOrder(tuple(9L, 3L), tuple(3L, 9L));
        // 参数顺序不影响结果集：调用方传 (blocker, blocked) 还是反过来都必须拿到同样两行
        assertThat(userFollowMapper.selectPairForUpdate(3L, 9L))
                .extracting(UserFollow::getFollowerId, UserFollow::getFolloweeId)
                .containsExactlyInAnyOrder(tuple(9L, 3L), tuple(3L, 9L));
    }

    @Test
    void selectPairForUpdateReturnsEmptyWhenOnlyOneDirectionExists() throws Exception {
        insertFollow(1L, 9L, 3L);

        assertThat(userFollowMapper.selectPairForUpdate(9L, 3L))
                .extracting(UserFollow::getFollowerId, UserFollow::getFolloweeId)
                .containsExactly(tuple(9L, 3L));
    }

    @Test
    void blockRemovesBothDirectionsAndDecrementsAllFourCounters() throws Exception {
        insertUser(3L, 1, 1);
        insertUser(9L, 1, 2);
        insertFollow(1L, 9L, 3L);
        insertFollow(2L, 3L, 9L);
        insertFollow(3L, 9L, 5L);

        service.block(9L, 3L);

        // 只删两人之间的双向关系，9 -> 5 必须原样保留（括号分组写错会在这里暴露）
        assertThat(followPairs()).containsExactly("9->5");
        assertThat(count("SELECT COUNT(*) FROM t_user_block")).isEqualTo(1L);
        assertThat(count("SELECT COUNT(*) FROM t_user_block WHERE blocker_id = 9 AND blocked_id = 3"))
                .isEqualTo(1L);
        // 9 -> 3：3 的粉丝 -1、9 的关注 -1；3 -> 9：9 的粉丝 -1、3 的关注 -1
        assertThat(countersOf(3L)).containsExactly(0L, 0L);
        assertThat(countersOf(9L)).containsExactly(0L, 1L);
    }

    @Test
    void repeatedBlockCleansHistoricalDirtyRowsWithoutDuplicatingRelation() throws Exception {
        insertUser(3L, 1, 1);
        insertUser(9L, 1, 1);
        // 历史脏数据：已拉黑却仍互关
        execute("INSERT INTO t_user_block (id, blocker_id, blocked_id) VALUES (100, 9, 3)");
        insertFollow(1L, 9L, 3L);
        insertFollow(2L, 3L, 9L);

        service.block(9L, 3L);

        assertThat(followPairs()).isEmpty();
        // 幂等：唯一键不重复插行
        assertThat(count("SELECT COUNT(*) FROM t_user_block")).isEqualTo(1L);
        assertThat(countersOf(3L)).containsExactly(0L, 0L);
        assertThat(countersOf(9L)).containsExactly(0L, 0L);
    }

    @Test
    void blockWithoutFollowsLeavesCountersUntouched() throws Exception {
        insertUser(3L, 0, 0);
        insertUser(9L, 0, 0);

        service.block(9L, 3L);

        assertThat(followPairs()).isEmpty();
        assertThat(countersOf(3L)).containsExactly(0L, 0L);
        assertThat(countersOf(9L)).containsExactly(0L, 0L);
        assertThat(count("SELECT COUNT(*) FROM t_user_block")).isEqualTo(1L);
    }

    // ===== 建表与夹具 =====

    private void createSchema() throws Exception {
        execute("CREATE TABLE t_user ("
                + "id BIGINT PRIMARY KEY,"
                + "status VARCHAR(16) NOT NULL,"
                + "follower_count INT NOT NULL DEFAULT 0,"
                + "following_count INT NOT NULL DEFAULT 0,"
                + "deleted INT NOT NULL DEFAULT 0)");
        execute("CREATE TABLE t_user_follow ("
                + "id BIGINT PRIMARY KEY,"
                + "follower_id BIGINT NOT NULL,"
                + "followee_id BIGINT NOT NULL,"
                + "created_at TIMESTAMP NULL)");
        execute("CREATE TABLE t_user_block ("
                + "id BIGINT PRIMARY KEY,"
                + "blocker_id BIGINT NOT NULL,"
                + "blocked_id BIGINT NOT NULL,"
                + "created_at TIMESTAMP NULL)");
    }

    private void insertUser(long id, int followerCount, int followingCount) throws Exception {
        execute("INSERT INTO t_user (id, status, follower_count, following_count) VALUES ("
                + id + ", 'ACTIVE', " + followerCount + ", " + followingCount + ")");
    }

    private void insertFollow(long id, long followerId, long followeeId) throws Exception {
        execute("INSERT INTO t_user_follow (id, follower_id, followee_id) VALUES ("
                + id + ", " + followerId + ", " + followeeId + ")");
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

    private List<String> followPairs() throws Exception {
        List<String> pairs = new ArrayList<>();
        try (Statement statement = session.getConnection().createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT follower_id, followee_id FROM t_user_follow ORDER BY follower_id, followee_id")) {
            while (rows.next()) {
                pairs.add(rows.getLong(1) + "->" + rows.getLong(2));
            }
        }
        return pairs;
    }

    private List<Long> countersOf(long userId) throws Exception {
        try (Statement statement = session.getConnection().createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT follower_count, following_count FROM t_user WHERE id = " + userId)) {
            assertThat(rows.next()).isTrue();
            return List.of(rows.getLong(1), rows.getLong(2));
        }
    }
}

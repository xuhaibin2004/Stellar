package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.InMemoryCacheStore;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.cache.BlockCache;
import com.stellarloft.identity.map.UserBlockMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.UserService;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.MyBatisExceptionTranslator;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 拉黑与关注在真实 H2 行锁下的并发竞态：验证统一升序锁序、幂等兜底与最终不变式。
 */
class BlockServiceImplConcurrencyTest {

    private static final int ROUNDS = 10;
    private static final long TIMEOUT_SECONDS = 30;

    private JdbcTemplate jdbc;
    private TransactionTemplate transactionTemplate;
    private BlockServiceImpl blockService;
    private FollowServiceImpl followService;
    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:block_concurrency_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=30000",
                "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        createSchema();

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment(
                "h2", new SpringManagedTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        configuration.addInterceptor(interceptor);
        configuration.addMapper(UserFollowMapper.class);
        configuration.addMapper(UserBlockMapper.class);
        configuration.addMapper(UserMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        SqlSessionTemplate session = new SqlSessionTemplate(factory, ExecutorType.SIMPLE,
                new MyBatisExceptionTranslator(dataSource, true));

        UserBlockMapper userBlockMapper = session.getMapper(UserBlockMapper.class);
        UserFollowMapper userFollowMapper = session.getMapper(UserFollowMapper.class);
        UserMapper userMapper = session.getMapper(UserMapper.class);
        BlockCache blockCache = new BlockCache(new JsonCache(new ObjectMapper(), new InMemoryCacheStore()));
        blockService = new BlockServiceImpl(userBlockMapper, userFollowMapper, userMapper,
                mock(UserSnapshotCache.class), blockCache, new BlockPrimaryReader(userBlockMapper),
                mock(ApplicationEventPublisher.class));
        followService = new FollowServiceImpl(userFollowMapper, userMapper, mock(UserService.class),
                blockService, mock(ApplicationEventPublisher.class), mock(UserSnapshotCache.class));
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        executor = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "block-concurrency");
            thread.setDaemon(true);
            return thread;
        });
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Test
    void blockAndFollowRaceNeverDeadlocksAndLeavesNoFollowRows() {
        for (int round = 0; round < ROUNDS; round++) {
            long blockerId = 1000L + round * 10L;
            long followerId = blockerId + 1L;
            insertUser(blockerId);
            insertUser(followerId);

            Outcome[] outcomes = runTogether(
                    () -> transactionTemplate.executeWithoutResult(
                            status -> blockService.block(blockerId, followerId)),
                    () -> transactionTemplate.executeWithoutResult(
                            status -> followService.follow(followerId, blockerId)));

            assertThat(outcomes[0].failure()).isNull();
            if (outcomes[1].failure() != null) {
                assertThat(outcomes[1].failure())
                        .isInstanceOf(BizException.class)
                        .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                                .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
            }
            assertBlockedPairWithoutFollows(blockerId, followerId);
        }
    }

    @Test
    void concurrentDuplicateBlockCallsBothSucceedAndKeepSingleRow() {
        for (int round = 0; round < ROUNDS; round++) {
            long blockerId = 2000L + round * 10L;
            long blockedId = blockerId + 1L;
            insertUser(blockerId);
            insertUser(blockedId);

            Outcome[] outcomes = runTogether(
                    () -> transactionTemplate.executeWithoutResult(
                            status -> blockService.block(blockerId, blockedId)),
                    () -> transactionTemplate.executeWithoutResult(
                            status -> blockService.block(blockerId, blockedId)));

            assertThat(outcomes[0].failure()).isNull();
            assertThat(outcomes[1].failure()).isNull();
            assertThat(count("SELECT COUNT(*) FROM t_user_block "
                    + "WHERE blocker_id = ? AND blocked_id = ?", blockerId, blockedId)).isEqualTo(1L);
            assertThat(countersOf(blockerId)).containsExactly(0L, 0L);
            assertThat(countersOf(blockedId)).containsExactly(0L, 0L);
        }
    }

    private Outcome[] runTogether(Runnable first, Runnable second) {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Future<Outcome> firstFuture = executor.submit(() -> {
            ready.countDown();
            await(start);
            return execute(first);
        });
        Future<Outcome> secondFuture = executor.submit(() -> {
            ready.countDown();
            await(start);
            return execute(second);
        });
        try {
            assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("等待并发线程就绪时被中断", e);
        }
        start.countDown();
        return new Outcome[]{await(firstFuture), await(secondFuture)};
    }

    private static Outcome execute(Runnable action) {
        try {
            action.run();
            return new Outcome(null);
        } catch (Throwable failure) {
            return new Outcome(failure);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("并发线程未在 " + TIMEOUT_SECONDS + "s 内同时就绪");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("等待并发起点时被中断", e);
        }
    }

    private static Outcome await(Future<Outcome> future) {
        try {
            return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("等待并发任务完成时被中断", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new AssertionError("并发任务未在 " + TIMEOUT_SECONDS + "s 内完成", e);
        }
    }

    private void assertBlockedPairWithoutFollows(long blockerId, long blockedId) {
        assertThat(count("SELECT COUNT(*) FROM t_user_block "
                + "WHERE blocker_id = ? AND blocked_id = ?", blockerId, blockedId)).isEqualTo(1L);
        assertThat(count("SELECT COUNT(*) FROM t_user_follow "
                        + "WHERE (follower_id = ? AND followee_id = ?) "
                        + "OR (follower_id = ? AND followee_id = ?)",
                blockerId, blockedId, blockedId, blockerId)).isZero();
        assertThat(countersOf(blockerId)).containsExactly(0L, 0L);
        assertThat(countersOf(blockedId)).containsExactly(0L, 0L);
    }

    private void createSchema() {
        jdbc.execute("CREATE TABLE t_user ("
                + "id BIGINT PRIMARY KEY,"
                + "username VARCHAR(64) NULL,"
                + "email VARCHAR(128) NULL,"
                + "email_verified_at TIMESTAMP NULL,"
                + "totp_secret VARCHAR(255) NULL,"
                + "totp_enabled_at TIMESTAMP NULL,"
                + "totp_last_used_step BIGINT NULL,"
                + "totp_required INT NULL,"
                + "phone VARCHAR(32) NULL,"
                + "password_hash VARCHAR(255) NULL,"
                + "nickname VARCHAR(64) NULL,"
                + "avatar_url VARCHAR(255) NULL,"
                + "bio VARCHAR(512) NULL,"
                + "role VARCHAR(16) NULL,"
                + "status VARCHAR(16) NOT NULL,"
                + "banned_until TIMESTAMP NULL,"
                + "muted_until TIMESTAMP NULL,"
                + "punish_reason VARCHAR(255) NULL,"
                + "deletion_frozen_at TIMESTAMP NULL,"
                + "post_count INT NOT NULL DEFAULT 0,"
                + "answer_count INT NOT NULL DEFAULT 0,"
                + "accepted_answer_count INT NOT NULL DEFAULT 0,"
                + "question_count INT NOT NULL DEFAULT 0,"
                + "follower_count INT NOT NULL DEFAULT 0,"
                + "following_count INT NOT NULL DEFAULT 0,"
                + "like_received_count INT NOT NULL DEFAULT 0,"
                + "reputation INT NOT NULL DEFAULT 0,"
                + "created_at TIMESTAMP NULL,"
                + "updated_at TIMESTAMP NULL,"
                + "deleted INT NOT NULL DEFAULT 0)");
        jdbc.execute("CREATE TABLE t_user_follow ("
                + "id BIGINT PRIMARY KEY,"
                + "follower_id BIGINT NOT NULL,"
                + "followee_id BIGINT NOT NULL,"
                + "created_at TIMESTAMP NULL,"
                + "CONSTRAINT uk_follow UNIQUE (follower_id, followee_id))");
        jdbc.execute("CREATE TABLE t_user_block ("
                + "id BIGINT PRIMARY KEY,"
                + "blocker_id BIGINT NOT NULL,"
                + "blocked_id BIGINT NOT NULL,"
                + "created_at TIMESTAMP NULL,"
                + "CONSTRAINT uk_blocker_blocked UNIQUE (blocker_id, blocked_id))");
    }

    private void insertUser(long id) {
        jdbc.update("INSERT INTO t_user (id, status, follower_count, following_count, deleted) "
                + "VALUES (?, 'ACTIVE', 0, 0, 0)", id);
    }

    private long count(String sql, Object... args) {
        Long count = jdbc.queryForObject(sql, Long.class, args);
        assertThat(count).isNotNull();
        return count;
    }

    private List<Long> countersOf(long userId) {
        return jdbc.query("SELECT follower_count, following_count FROM t_user WHERE id = ?",
                        (rows, rowNum) -> List.of(rows.getLong(1), rows.getLong(2)), userId)
                .get(0);
    }

    private record Outcome(Throwable failure) {
    }
}

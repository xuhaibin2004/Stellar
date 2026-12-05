package com.stellarloft.content.map;

import com.stellarloft.content.entity.ContentUserProjection;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 用户投影 Mapper 的真实 SQL 回归（H2 {@code MODE=MySQL}）。
 *
 * <p>表结构直接执行 {@code V57__content_user_projection.sql} 原文：迁移脚本与测试不会漂移。
 *
 * <p>核心语义（Phase 3 的「乱序不覆盖」）：
 * <ul>
 *   <li>不存在 → 插入；</li>
 *   <li>存在且 version 更大 → 覆盖；</li>
 *   <li>存在但 version 更小 / 相等 → 丢弃（旧事件不得把封禁状态改回 ACTIVE）。</li>
 * </ul>
 *
 * <p>{@code insertIfAbsent} 曾用 {@code INSERT ... SELECT ... WHERE NOT EXISTS}，
 * 在 MySQL 8.0 上必报 ERROR 1064 且并发下会撞主键（P0-2）。这里用真实 SQL 执行
 * 覆盖「语法可执行」与「并发插重不抛异常」两条验收线。
 */
class ContentUserProjectionMapperTest {

    private static final String V57_SCRIPT = "db/migration-legacy/V57__content_user_projection.sql";

    private DataSource dataSource;
    private SqlSession session;
    private ContentUserProjectionMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:projection_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        createSchema(dataSource);

        session = newSession();
        mapper = session.getMapper(ContentUserProjectionMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void insertsWhenAbsentThenUpdatesOnlyWhenVersionIsNewer() {
        assertThat(mapper.insertIfAbsent(projection(7L, "ACTIVE", 0, 100L))).isEqualTo(1);
        assertThat(mapper.selectByUserId(7L).getStatus()).isEqualTo("ACTIVE");

        // 旧事件（version 更小）不得覆盖
        assertThat(mapper.updateIfNewer(projection(7L, "BANNED", 0, 90L))).isZero();
        assertThat(mapper.selectByUserId(7L).getStatus()).isEqualTo("ACTIVE");

        // 新事件（version 更大）覆盖
        assertThat(mapper.updateIfNewer(projection(7L, "BANNED", 0, 110L))).isEqualTo(1);
        ContentUserProjection banned = mapper.selectByUserId(7L);
        assertThat(banned.getStatus()).isEqualTo("BANNED");
        assertThat(banned.getVersion()).isEqualTo(110L);

        // 相同 version 幂等（重复投递不产生写入）
        assertThat(mapper.updateIfNewer(projection(7L, "ACTIVE", 0, 110L))).isZero();
        assertThat(mapper.selectByUserId(7L).getStatus()).isEqualTo("BANNED");
    }

    @Test
    void insertIfAbsentDoesNotDuplicateExistingRow() {
        assertThat(mapper.insertIfAbsent(projection(7L, "ACTIVE", 0, 100L))).isEqualTo(1);
        assertThat(mapper.insertIfAbsent(projection(7L, "DISABLED", 1, 200L))).isZero();
        assertThat(mapper.selectByUserId(7L).getStatus()).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("并发插重不抛 DuplicateKeyException，且只有一方写入成功")
    void concurrentInsertRacesAreAbsorbed() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>(threads);
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try (SqlSession concurrent = newSession()) {
                        return concurrent.getMapper(ContentUserProjectionMapper.class)
                                .insertIfAbsent(projection(42L, "ACTIVE", 0, 100L));
                    }
                }));
            }
            start.countDown();

            int inserted = 0;
            for (Future<Integer> future : futures) {
                // get() 会把任何 DuplicateKeyException 原样抛出，即并发插重未被吸收
                inserted += future.get(15, TimeUnit.SECONDS);
            }

            assertThat(inserted).as("并发插重必须恰好只有一方写入成功").isEqualTo(1);
            assertThat(rowCount(42L)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void deletedFlagAndAvatarRoundTrip() {
        ContentUserProjection row = projection(9L, "DISABLED", 1, 300L);
        row.setAvatarUrl("/uploads/avatars/a.png");
        row.setNickname("已注销用户");
        mapper.insertIfAbsent(row);

        ContentUserProjection loaded = mapper.selectByUserId(9L);
        assertThat(loaded.getDeleted()).isEqualTo(1);
        assertThat(loaded.getAvatarUrl()).isEqualTo("/uploads/avatars/a.png");
        assertThat(loaded.getNickname()).isEqualTo("已注销用户");
    }

    private SqlSession newSession() {
        MybatisConfigurationHolder holder = new MybatisConfigurationHolder(dataSource);
        return holder.factory.openSession(true);
    }

    private int rowCount(Long userId) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT COUNT(*) FROM t_content_user_projection WHERE user_id = " + userId)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static ContentUserProjection projection(Long userId, String status, int deleted, long version) {
        ContentUserProjection row = new ContentUserProjection();
        row.setUserId(userId);
        row.setUsername("u" + userId);
        row.setNickname("U" + userId);
        row.setRole("USER");
        row.setStatus(status);
        row.setDeleted(deleted);
        row.setVersion(version);
        row.setUpdatedAt(LocalDateTime.of(2026, 12, 3, 12, 0));
        return row;
    }

    /** 直接执行 V57 原文（剥注释、按分号切分），保证建表脚本本身可跑通 */
    private static void createSchema(DataSource dataSource) throws Exception {
        String script = new String(new ClassPathResource(V57_SCRIPT).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        StringBuilder cleaned = new StringBuilder(script.length());
        for (String line : script.split("\n")) {
            if (line.trim().startsWith("--")) {
                continue;
            }
            cleaned.append(line).append('\n');
        }
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            for (String sql : cleaned.toString().split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql);
                }
            }
        }
    }

    /** 复用与生产一致的 MyBatis-Plus 配置（下划线转驼峰 + 实体元数据） */
    private static final class MybatisConfigurationHolder {
        private final SqlSessionFactory factory;

        private MybatisConfigurationHolder(DataSource dataSource) {
            org.apache.ibatis.session.Configuration configuration =
                    new org.apache.ibatis.session.Configuration(
                            new Environment("test", new JdbcTransactionFactory(), dataSource));
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.addMapper(ContentUserProjectionMapper.class);
            this.factory = new SqlSessionFactoryBuilder().build(configuration);
        }
    }
}

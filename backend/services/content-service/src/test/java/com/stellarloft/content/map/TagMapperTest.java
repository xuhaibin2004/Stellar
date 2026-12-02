package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.content.config.TagProperties;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.service.impl.TagServiceImpl;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class TagMapperTest {

    private SqlSessionFactory factory;
    private SqlSession session;
    private TagMapper tagMapper;

    @BeforeEach
    void setUp() throws SQLException {
        UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:tag-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=5000", "sa", "");
        Environment environment = new Environment("test", new JdbcTransactionFactory(), dataSource);
        MybatisConfiguration configuration = new MybatisConfiguration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(TagMapper.class);
        factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        tagMapper = session.getMapper(TagMapper.class);
        session.getConnection().createStatement().execute("""
                CREATE TABLE t_tag (
                    id BIGINT PRIMARY KEY,
                    name VARCHAR_IGNORECASE(20) NOT NULL UNIQUE,
                    post_count INT NOT NULL DEFAULT 0,
                    question_count INT NOT NULL DEFAULT 0,
                    follower_count INT NOT NULL DEFAULT 0,
                    is_active TINYINT NOT NULL DEFAULT 1,
                    description VARCHAR(200) NULL,
                    created_at TIMESTAMP,
                    updated_at TIMESTAMP
                )
                """);
        session.getConnection().createStatement().execute("""
                CREATE TABLE t_tag_alias (
                    id BIGINT PRIMARY KEY,
                    alias VARCHAR_IGNORECASE(20) NOT NULL UNIQUE,
                    tag_id BIGINT NOT NULL,
                    source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
                    merged_from_tag_id BIGINT NULL,
                    created_by BIGINT NULL,
                    created_at TIMESTAMP
                )
                """);
        session.getConnection().createStatement().execute("""
                CREATE TABLE t_post (
                    id BIGINT PRIMARY KEY,
                    deleted INT NOT NULL DEFAULT 0,
                    status VARCHAR(20) NOT NULL
                )
                """);
        session.getConnection().createStatement().execute("""
                CREATE TABLE t_question (
                    id BIGINT PRIMARY KEY,
                    deleted INT NOT NULL DEFAULT 0,
                    status VARCHAR(20) NOT NULL
                )
                """);
        session.getConnection().createStatement().execute("""
                CREATE TABLE t_post_tag (
                    id BIGINT PRIMARY KEY,
                    post_id BIGINT NOT NULL,
                    tag_id BIGINT NOT NULL
                )
                """);
        session.getConnection().createStatement().execute("""
                CREATE TABLE t_question_tag (
                    id BIGINT PRIMARY KEY,
                    question_id BIGINT NOT NULL,
                    tag_id BIGINT NOT NULL
                )
                """);
        session.getConnection().createStatement().executeUpdate("INSERT INTO t_tag (id, name) VALUES (1, 'java')");
    }

    @AfterEach
    void tearDown() throws SQLException {
        if (session != null) {
            session.close();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "post,DRAFT", "post,PENDING", "post,REJECTED", "post,PUBLISHED", "post,HIDDEN",
            "question,DRAFT", "question,PENDING", "question,REJECTED", "question,PUBLISHED", "question,HIDDEN"
    })
    void liveContentInAnyStatusPreventsTagDeletion(String contentType, String status) throws SQLException {
        if ("post".equals(contentType)) {
            session.getConnection().createStatement().executeUpdate(
                    "INSERT INTO t_post (id, status) VALUES (10, '%s')".formatted(status));
            session.getConnection().createStatement().executeUpdate(
                    "INSERT INTO t_post_tag (id, post_id, tag_id) VALUES (10, 10, 1)");
        } else {
            session.getConnection().createStatement().executeUpdate(
                    "INSERT INTO t_question (id, status) VALUES (10, '%s')".formatted(status));
            session.getConnection().createStatement().executeUpdate(
                    "INSERT INTO t_question_tag (id, question_id, tag_id) VALUES (10, 10, 1)");
        }

        assertThat(tagMapper.hasContentRelations(1L)).isTrue();
        assertThatThrownBy(() -> service(session.getMapper(TagMapper.class)).deleteIfEmpty(1L))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        assertThat(tagMapper.selectById(1L)).isNotNull();
    }

    @Test
    void relationsToDeletedContentDoNotPreventDeletion() throws SQLException {
        session.getConnection().createStatement().executeUpdate(
                "INSERT INTO t_post (id, deleted, status) VALUES (10, 1, 'PUBLISHED')");
        session.getConnection().createStatement().executeUpdate(
                "INSERT INTO t_post_tag (id, post_id, tag_id) VALUES (10, 10, 1)");
        session.getConnection().createStatement().executeUpdate(
                "INSERT INTO t_question (id, deleted, status) VALUES (20, 1, 'PUBLISHED')");
        session.getConnection().createStatement().executeUpdate(
                "INSERT INTO t_question_tag (id, question_id, tag_id) VALUES (20, 20, 1)");

        assertThat(tagMapper.hasContentRelations(1L)).isFalse();
        service(tagMapper).deleteIfEmpty(1L);

        assertThat(tagMapper.selectById(1L)).isNull();
    }

    @Test
    void concurrentDeletesAllowExactlyOneWinner() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<ErrorCode> first = executor.submit(() -> deleteConcurrently(start));
            Future<ErrorCode> second = executor.submit(() -> deleteConcurrently(start));
            start.countDown();

            assertThat(Arrays.asList(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(null, ErrorCode.NOT_FOUND);
            assertThat(tagMapper.selectById(1L)).isNull();
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private ErrorCode deleteConcurrently(CountDownLatch start) throws Exception {
        try (SqlSession sqlSession = factory.openSession(false)) {
            TagServiceImpl tagService = service(sqlSession.getMapper(TagMapper.class));
            start.await();
            try {
                tagService.deleteIfEmpty(1L);
                sqlSession.commit();
                return null;
            } catch (BizException error) {
                sqlSession.rollback();
                return error.getErrorCode();
            }
        }
    }

    private static TagServiceImpl service(TagMapper mapper) {
        return new TagServiceImpl(mapper, mock(TagAliasMapper.class), mock(TagFollowMapper.class),
                mock(PostTagMapper.class), mock(JsonCache.class),
                new SensitiveContentGuard(new SensitiveWordMatcher(null)), new TagProperties());
    }
}

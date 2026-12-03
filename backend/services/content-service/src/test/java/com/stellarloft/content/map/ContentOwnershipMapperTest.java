package com.stellarloft.content.map;

import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ContentOwnershipMapper} 真实 SQL 测试：验证 6 类内容都能**绕过逻辑删除**读到作者。
 *
 * <p>这是 {@code CONTENT_DELETE} 申诉归属强校验的地基——如果这些 {@code @Select}
 * 被误加 {@code deleted = 0}，或被改回 MyBatis-Plus 自动 SQL，已删除内容的归属就会读不到，
 * 任何登录用户都能替他人被删内容提交申诉并借详情泄露他人的原删除理由。
 */
class ContentOwnershipMapperTest {

    /** 测试用作者 ID */
    private static final long AUTHOR_ID = 10L;

    private SqlSession session;
    private ContentOwnershipMapper mapper;

    @BeforeEach
    void setUp() throws SQLException {
        UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:ownership-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Environment environment = new Environment("test", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ContentOwnershipMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(ContentOwnershipMapper.class);
        for (String table : List.of("t_post", "t_question", "t_answer",
                "t_comment", "t_answer_comment", "t_question_comment")) {
            session.getConnection().createStatement().execute("""
                    CREATE TABLE %s (
                        id BIGINT PRIMARY KEY,
                        author_id BIGINT NOT NULL,
                        deleted INT NOT NULL DEFAULT 0
                    )
                    """.formatted(table));
            session.getConnection().createStatement().executeUpdate("""
                    INSERT INTO %s (id, author_id, deleted) VALUES
                    (1, %d, 0),
                    (2, %d, 1),
                    (3, 99, 1)
                    """.formatted(table, AUTHOR_ID, AUTHOR_ID));
        }
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "QUESTION", "ANSWER", "COMMENT", "ANSWER_COMMENT", "QUESTION_COMMENT"})
    void readsAuthorEvenWhenRowIsLogicallyDeleted(String targetType) {
        ContentOwnershipRow live = load(targetType, 1L);
        ContentOwnershipRow deleted = load(targetType, 2L);

        assertThat(live).isNotNull();
        assertThat(live.getAuthorId()).isEqualTo(AUTHOR_ID);
        assertThat(live.getDeleted()).isFalse();

        // 核心断言：deleted=1 的行仍必须能读到作者，否则归属无法强校验
        assertThat(deleted).isNotNull();
        assertThat(deleted.getAuthorId()).isEqualTo(AUTHOR_ID);
        assertThat(deleted.getDeleted()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "QUESTION", "ANSWER", "COMMENT", "ANSWER_COMMENT", "QUESTION_COMMENT"})
    void returnsNullForPhysicallyMissingTarget(String targetType) {
        assertThat(load(targetType, 404L)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "QUESTION", "ANSWER", "COMMENT", "ANSWER_COMMENT", "QUESTION_COMMENT"})
    void exposesAuthorOfAnotherUserFaithfully(String targetType) {
        // 归属判断必须由调用方做：Mapper 只如实返回作者，不做任何过滤
        assertThat(load(targetType, 3L).getAuthorId()).isEqualTo(99L);
    }

    private ContentOwnershipRow load(String targetType, long id) {
        return switch (targetType) {
            case "POST" -> mapper.selectPostOwnership(id);
            case "QUESTION" -> mapper.selectQuestionOwnership(id);
            case "ANSWER" -> mapper.selectAnswerOwnership(id);
            case "COMMENT" -> mapper.selectCommentOwnership(id);
            case "ANSWER_COMMENT" -> mapper.selectAnswerCommentOwnership(id);
            case "QUESTION_COMMENT" -> mapper.selectQuestionCommentOwnership(id);
            default -> throw new IllegalArgumentException(targetType);
        };
    }
}

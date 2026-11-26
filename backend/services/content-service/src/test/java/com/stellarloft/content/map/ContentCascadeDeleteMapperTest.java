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

class ContentCascadeDeleteMapperTest {

    private SqlSessionFactory factory;
    private SqlSession session;
    private ContentCascadeDeleteMapper mapper;

    @BeforeEach
    void setUp() throws SQLException {
        UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:cascade-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Environment environment = new Environment("test", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ContentCascadeDeleteMapper.class);
        factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(ContentCascadeDeleteMapper.class);
        for (String table : List.of("t_comment", "t_answer_comment", "t_question_comment")) {
            session.getConnection().createStatement().execute("""
                    CREATE TABLE %s (
                        id BIGINT PRIMARY KEY,
                        parent_id BIGINT,
                        root_id BIGINT,
                        deleted INT NOT NULL DEFAULT 0
                    )
                    """.formatted(table));
            session.getConnection().createStatement().executeUpdate("""
                    INSERT INTO %s (id, parent_id, root_id, deleted) VALUES
                    (1, NULL, NULL, 0),
                    (2, 1, 1, 0),
                    (3, 2, 1, 0),
                    (4, 3, 1, 0),
                    (5, NULL, NULL, 0),
                    (6, 5, 5, 0),
                    (7, 4, 1, 1),
                    (8, 7, 1, 0)
                    """.formatted(table));
        }
    }

    @AfterEach
    void tearDown() throws SQLException {
        if (session != null) {
            session.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"post", "answer", "question"})
    void selectsOnlyLiveDescendantsOfRequestedTree(String type) {
        List<Long> ids = switch (type) {
            case "post" -> mapper.selectPostCommentTree(1L);
            case "answer" -> mapper.selectAnswerCommentTree(1L);
            default -> mapper.selectQuestionCommentTree(1L);
        };

        assertThat(ids).containsExactly(1L, 2L, 3L, 4L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"post", "answer", "question"})
    void deletingReplyDoesNotIncludeSiblingsOrAlreadyDeletedRoot(String type) {
        List<Long> replyTree = switch (type) {
            case "post" -> mapper.selectPostCommentTree(2L);
            case "answer" -> mapper.selectAnswerCommentTree(2L);
            default -> mapper.selectQuestionCommentTree(2L);
        };
        List<Long> deletedTree = switch (type) {
            case "post" -> mapper.selectPostCommentTree(7L);
            case "answer" -> mapper.selectAnswerCommentTree(7L);
            default -> mapper.selectQuestionCommentTree(7L);
        };

        assertThat(replyTree).containsExactly(2L, 3L, 4L);
        assertThat(deletedTree).isEmpty();
    }
}

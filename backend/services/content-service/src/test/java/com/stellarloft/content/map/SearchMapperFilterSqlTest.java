package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.stellarloft.content.domain.service.SearchQueryNormalizer;
import com.stellarloft.content.support.PostSearchRow;
import com.stellarloft.content.support.SearchFilter;
import com.stellarloft.content.support.SearchTagRow;
import com.stellarloft.content.support.TagRow;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * 搜索过滤与排序的 H2 实测（fulltext=false 的 LIKE 分支可执行；全文 MATCH 分支只能靠 SQL 文本断言 + 真库冒烟）：
 * 4.2 过滤矩阵逐维度生效、4.3 hot / likes 白名单排序的真实顺序、封禁 / 拉黑门与过滤叠加，
 * 以及模块 C（6.x）的标签命中、外层括号不泄漏、tag_hit 排序与批量标签加载。
 */
class SearchMapperFilterSqlTest {

    private SqlSessionFactory factory;
    private SqlSession session;
    private SearchMapper mapper;

    @BeforeEach
    void setUp() throws SQLException {
        // NON_KEYWORDS=ROLE：t_user.role 是生产列名，H2 需显式解除关键字
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:search-filter-" + System.nanoTime()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=ROLE",
                "sa", "");
        Environment environment = new Environment("test", new JdbcTransactionFactory(), dataSource);
        MybatisConfiguration configuration = new MybatisConfiguration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(SearchMapper.class);
        factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        mapper = session.getMapper(SearchMapper.class);
        createSchema(dataSource);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    private static void createSchema(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE t_content_user_projection (
                        user_id BIGINT PRIMARY KEY, deleted INT NOT NULL DEFAULT 0, status VARCHAR(16) NOT NULL,
                        username VARCHAR(50), nickname VARCHAR(50), avatar_url VARCHAR(255), role VARCHAR(16)
                    )""");
            statement.execute("CREATE TABLE t_board (id BIGINT PRIMARY KEY, name VARCHAR(50))");
            statement.execute("""
                    CREATE TABLE t_post (
                        id BIGINT PRIMARY KEY, deleted INT NOT NULL DEFAULT 0, status VARCHAR(16) NOT NULL,
                        author_id BIGINT, board_id BIGINT, title VARCHAR(200), content_md VARCHAR(500),
                        published_at TIMESTAMP, view_count INT, like_count INT NOT NULL DEFAULT 0,
                        comment_count INT NOT NULL DEFAULT 0, hot_score INT NOT NULL DEFAULT 0
                    )""");
            statement.execute("""
                    CREATE TABLE t_question (
                        id BIGINT PRIMARY KEY, deleted INT NOT NULL DEFAULT 0, status VARCHAR(16) NOT NULL,
                        author_id BIGINT, board_id BIGINT, title VARCHAR(200), content_md VARCHAR(500),
                        created_at TIMESTAMP, view_count INT, answer_count INT NOT NULL DEFAULT 0,
                        accepted_answer_id BIGINT, hot_score INT NOT NULL DEFAULT 0
                    )""");
            statement.execute("""
                    CREATE TABLE t_answer (
                        id BIGINT PRIMARY KEY, deleted INT NOT NULL DEFAULT 0, status VARCHAR(16) NOT NULL,
                        author_id BIGINT, question_id BIGINT, content_md VARCHAR(500), created_at TIMESTAMP,
                        upvote_count INT NOT NULL DEFAULT 0, downvote_count INT NOT NULL DEFAULT 0,
                        is_accepted INT NOT NULL DEFAULT 0
                    )""");
            statement.execute("""
                    CREATE TABLE t_post_tag (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL, tag_id BIGINT NOT NULL)""");
            statement.execute("""
                    CREATE TABLE t_question_tag (id BIGINT PRIMARY KEY, question_id BIGINT NOT NULL,
                        tag_id BIGINT NOT NULL)""");
            // 标签治理（V51）：名称 / 别名用 VARCHAR_IGNORECASE 模拟 MySQL 的 utf8mb4_0900_ai_ci，
            // 否则大小写不敏感相关的用例在 H2 上与真库表现不一致
            statement.execute("""
                    CREATE TABLE t_tag (
                        id BIGINT PRIMARY KEY,
                        name VARCHAR_IGNORECASE(20) NOT NULL UNIQUE,
                        post_count INT NOT NULL DEFAULT 0,
                        question_count INT NOT NULL DEFAULT 0,
                        is_active TINYINT NOT NULL DEFAULT 1,
                        description VARCHAR(200) NULL,
                        created_at TIMESTAMP,
                        updated_at TIMESTAMP
                    )""");
            statement.execute("""
                    CREATE TABLE t_tag_alias (
                        id BIGINT PRIMARY KEY,
                        alias VARCHAR_IGNORECASE(20) NOT NULL UNIQUE,
                        tag_id BIGINT NOT NULL,
                        source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
                        merged_from_tag_id BIGINT NULL,
                        created_by BIGINT NULL,
                        created_at TIMESTAMP
                    )""");
        }
    }

    // ===== 种子数据：板块 1/2，作者 100（启用）/ 101（封禁）/ 102（被拉黑口径由调用方传 blockedIds） =====

    private void seedContent() throws SQLException {
        Statement statement = session.getConnection().createStatement();
        statement.executeUpdate("INSERT INTO t_content_user_projection (user_id, status, username, nickname, role) VALUES "
                + "(100, 'ACTIVE', 'alice', 'Alice', 'USER'),"
                + "(101, 'BANNED', 'banned', 'Banned', 'USER'),"
                + "(102, 'ACTIVE', 'blocked', 'Blocked', 'USER')");
        statement.executeUpdate("INSERT INTO t_board (id, name) VALUES (1, '主板块'), (2, '次板块')");
        // 帖子：p10=板块1/作者100/赞10/热度30；p11=板块2/作者100/赞20/热度10；p12=板块1/作者101(封禁)；p13=板块1/作者102
        statement.executeUpdate("""
                INSERT INTO t_post (id, status, author_id, board_id, title, content_md, published_at,
                                    like_count, comment_count, hot_score) VALUES
                (10, 'PUBLISHED', 100, 1, 'spring guide', 'spring post about boards', TIMESTAMP '2026-11-30 23:00:00', 10, 1, 30),
                (11, 'PUBLISHED', 100, 2, 'other post', 'nothing special', TIMESTAMP '2026-11-01 08:00:00', 20, 0, 10),
                (12, 'PUBLISHED', 101, 1, 'banned author post', 'spring here', TIMESTAMP '2026-11-15 10:00:00', 0, 0, 99),
                (13, 'PUBLISHED', 102, 1, 'blocked author post', 'spring too', TIMESTAMP '2026-11-20 10:00:00', 0, 0, 50)""");
        // 标签关联：p10 → 标签 200；p11 → 标签 201
        statement.executeUpdate("""
                INSERT INTO t_post_tag (id, post_id, tag_id) VALUES (1, 10, 200), (2, 11, 201)""");
        // 问题：q30=板块1/已采纳(accepted=31)/热度50；q31=板块2/未采纳；q32=板块1/作者101(封禁)
        statement.executeUpdate("""
                INSERT INTO t_question (id, status, author_id, board_id, title, content_md, created_at,
                                        answer_count, accepted_answer_id, hot_score) VALUES
                (30, 'PUBLISHED', 100, 1, 'java question', 'about java', TIMESTAMP '2026-11-30 22:00:00', 1, 31, 50),
                (31, 'PUBLISHED', 100, 2, 'unsolved question', 'still open', TIMESTAMP '2026-11-02 09:00:00', 0, NULL, 20),
                (32, 'PUBLISHED', 101, 1, 'banned question', 'java again', TIMESTAMP '2026-11-18 09:00:00', 0, NULL, 80)""");
        statement.executeUpdate("""
                INSERT INTO t_question_tag (id, question_id, tag_id) VALUES (1, 30, 200), (2, 31, 201)""");
        // 回答：a40=q30(已采纳,赞15/踩0)/作者100；a41=q31(未采纳,赞3/踩2)/作者100；a42=q30(未采纳,赞1/踩0)/作者101(封禁)
        statement.executeUpdate("""
                INSERT INTO t_answer (id, status, author_id, question_id, content_md, created_at,
                                      upvote_count, downvote_count, is_accepted) VALUES
                (40, 'PUBLISHED', 100, 30, 'java answer', TIMESTAMP '2026-11-30 23:30:00', 15, 0, 1),
                (41, 'PUBLISHED', 100, 31, 'answer on unsolved', TIMESTAMP '2026-11-03 09:00:00', 3, 2, 0),
                (42, 'PUBLISHED', 101, 30, 'banned answer', TIMESTAMP '2026-11-19 09:00:00', 1, 0, 0)""");
        // 标签：200=C++（启用）、201=Java（启用）、202=Legacy（停用）；别名 cpp→200、legacy-alias→202
        statement.executeUpdate("INSERT INTO t_tag (id, name, is_active) VALUES "
                + "(200, 'C++', 1), (201, 'Java', 1), (202, 'Legacy', 0)");
        statement.executeUpdate("INSERT INTO t_tag_alias (id, alias, tag_id, source) VALUES "
                + "(1, 'cpp', 200, 'MANUAL'), (2, 'legacy-alias', 202, 'MANUAL')");
        statement.close();
    }

    private static List<String> patterns(String term) {
        return SearchQueryNormalizer.containsPatterns(SearchQueryNormalizer.terms(term));
    }

    private static String booleanQuery(String term) {
        return SearchQueryNormalizer.booleanQuery(SearchQueryNormalizer.terms(term));
    }

    /**
     * 标签页签 / 联想的种子（与 {@link #seedContent} 的 200-202 并存，ID 从 203 起，别名从 3 起）：
     * 203 Kotlin（别名 协程）、204 GraphQL（别名 graph，名称与别名同时含关键词）、
     * 205 Spring Boot（别名 spring-boot，多词名称）、206 Redis（别名 缓存）。
     */
    private void seedSearchTags() throws SQLException {
        Statement statement = session.getConnection().createStatement();
        statement.executeUpdate("INSERT INTO t_tag (id, name, is_active) VALUES "
                + "(203, 'Kotlin', 1), (204, 'GraphQL', 1), (205, 'Spring Boot', 1), (206, 'Redis', 1)");
        statement.executeUpdate("INSERT INTO t_tag_alias (id, alias, tag_id, source) VALUES "
                + "(3, '协程', 203, 'MANUAL'), (4, 'graph', 204, 'MANUAL'),"
                + " (5, 'spring-boot', 205, 'MANUAL'), (6, '缓存', 206, 'MANUAL')");
        statement.close();
    }

    // ===== boardId / tagId / authorId / 时间范围 / solved 逐维度（4.2 矩阵） =====

    @Test
    void boardIdFiltersAllThreeContentTypes() throws SQLException {
        seedContent();
        SearchFilter board1 = new SearchFilter(1L, null, null, null, null, null);
        SearchFilter board2 = new SearchFilter(2L, null, null, null, null, null);

        // 板块 1 可见帖子：p10（p12 封禁作者、p13 拉黑作者被门排除）
        assertThat(mapper.countPosts(booleanQuery("spring"), patterns("spring"), false, List.of(102L), board1,
                null)).isEqualTo(1);
        assertThat(mapper.searchPosts(booleanQuery("spring"), patterns("spring"), false, "latest", 0, 50,
                List.of(102L), board1, null)).extracting(PostSearchRow::getId).containsExactly(10L);
        // 板块 2
        assertThat(mapper.countPosts(booleanQuery("post"), patterns("post"), false, List.of(), board2, null))
                .isEqualTo(1);
        // 问题：板块 1 可见 q30（q32 封禁作者被门排除）；回答按所属问题板块过滤
        assertThat(mapper.countQuestions(booleanQuery("java"), patterns("java"), false, List.of(), board1, null))
                .isEqualTo(1);
        assertThat(mapper.countAnswers(booleanQuery("answer"), patterns("answer"), false, List.of(), board1))
                .isEqualTo(1);
        assertThat(mapper.countAnswers(booleanQuery("answer"), patterns("answer"), false, List.of(), board2))
                .isEqualTo(1);
    }

    @Test
    void tagIdExistsFiltersPostsQuestionsAndAnswersViaQuestionTag() throws SQLException {
        seedContent();
        SearchFilter tag200 = new SearchFilter(null, 200L, null, null, null, null);
        SearchFilter tag201 = new SearchFilter(null, 201L, null, null, null, null);

        assertThat(mapper.searchPosts(booleanQuery("spring"), patterns("spring"), false, "latest", 0, 50,
                List.of(), tag200, null)).extracting(PostSearchRow::getId).containsExactly(10L);
        assertThat(mapper.countPosts(booleanQuery("spring"), patterns("spring"), false, List.of(), tag201, null))
                .isEqualTo(0);
        // 列表侧同样按 tagId 过滤：p11 只打了 201，不能被 200 的过滤带出来
        assertThat(mapper.searchPosts(booleanQuery("post"), patterns("post"), false, "latest", 0, 50,
                List.of(), tag201, null)).extracting(PostSearchRow::getId).containsExactly(11L);
        assertThat(mapper.searchPosts(booleanQuery("post"), patterns("post"), false, "latest", 0, 50,
                List.of(), tag200, null)).extracting(PostSearchRow::getId).containsExactly(10L);
        // 问题打标签 200 → 命中 q30；回答经 a.question_id 关联同样命中（a40 归 q30）
        assertThat(mapper.countQuestions(booleanQuery("java"), patterns("java"), false, List.of(), tag200, null))
                .isEqualTo(1);
        assertThat(mapper.countAnswers(booleanQuery("answer"), patterns("answer"), false, List.of(), tag200))
                .isEqualTo(1);
        assertThat(mapper.countAnswers(booleanQuery("answer"), patterns("answer"), false, List.of(), tag201))
                .isEqualTo(1);
        // 列表侧：问题的 EXISTS 走 t_question_tag，回答的 EXISTS 走「所属问题的」标签关联
        assertThat(mapper.searchQuestions(booleanQuery("question"), patterns("question"), false, "latest", 0, 50,
                List.of(), tag200, null)).extracting(row -> row.getId()).containsExactly(30L);
        assertThat(mapper.searchQuestions(booleanQuery("question"), patterns("question"), false, "latest", 0, 50,
                List.of(), tag201, null)).extracting(row -> row.getId()).containsExactly(31L);
        assertThat(mapper.searchAnswers(booleanQuery("answer"), patterns("answer"), false, "latest", 0, 50,
                List.of(), tag200)).extracting(row -> row.getId()).containsExactly(40L);
        assertThat(mapper.searchAnswers(booleanQuery("answer"), patterns("answer"), false, "latest", 0, 50,
                List.of(), tag201)).extracting(row -> row.getId()).containsExactly(41L);
    }

    @Test
    void authorIdFiltersContentByItsOwnAuthor() throws SQLException {
        seedContent();
        SearchFilter alice = new SearchFilter(null, null, 100L, null, null, null);

        assertThat(mapper.searchPosts(booleanQuery("post"), patterns("post"), false, "latest", 0, 50,
                List.of(), alice, null)).extracting(PostSearchRow::getId).containsExactlyInAnyOrder(10L, 11L);
        assertThat(mapper.countQuestions(booleanQuery("question"), patterns("question"), false, List.of(), alice,
                null)).isEqualTo(2);
        assertThat(mapper.countAnswers(booleanQuery("answer"), patterns("answer"), false, List.of(), alice))
                .isEqualTo(2);
    }

    @Test
    void dateRangeIncludesToDayEndAndExcludesNextDay() throws SQLException {
        seedContent();
        // to=2026-11-30 → toExclusive=12-01 00:00：p10（11-30 23:00）与 p11（11-01 08:00）都在 11 月区间内
        SearchFilter november = new SearchFilter(null, null, null,
                LocalDateTime.of(2026, 11, 1, 0, 0), LocalDateTime.of(2026, 12, 1, 0, 0), null);
        SearchFilter afterNov = new SearchFilter(null, null, null,
                LocalDateTime.of(2026, 12, 1, 0, 0), LocalDateTime.of(2027, 1, 1, 0, 0), null);

        assertThat(mapper.searchPosts(booleanQuery("post"), patterns("post"), false, "latest", 0, 50,
                List.of(102L), november, null)).extracting(PostSearchRow::getId).containsExactly(10L, 11L);
        assertThat(mapper.countPosts(booleanQuery("post"), patterns("post"), false, List.of(), afterNov, null))
                .isEqualTo(0);
        // 问题的 created_at 与回答的 created_at 同口径（q30 11-30、q31 11-02；a40 11-30、a41 11-03，a42 封禁被门排除）
        assertThat(mapper.countQuestions(booleanQuery("question"), patterns("question"), false, List.of(), november,
                null)).isEqualTo(2);
        assertThat(mapper.countAnswers(booleanQuery("answer"), patterns("answer"), false, List.of(), november))
                .isEqualTo(2);
    }

    @Test
    void solvedFiltersQuestionsAndAnswersByAcceptedAnswer() throws SQLException {
        seedContent();
        SearchFilter solved = new SearchFilter(null, null, null, null, null, true);
        SearchFilter unsolved = new SearchFilter(null, null, null, null, null, false);

        // 已解决：q30（accepted=31）；其下的回答 a40 / a42 都算「已解决的问题的回答」（a42 封禁被门排除）
        assertThat(mapper.countQuestions(booleanQuery("question"), patterns("question"), false, List.of(), solved,
                null)).isEqualTo(1);
        assertThat(mapper.countAnswers(booleanQuery("answer"), patterns("answer"), false, List.of(), solved))
                .isEqualTo(1);
        // 未解决：q31；a41
        assertThat(mapper.countQuestions(booleanQuery("question"), patterns("question"), false, List.of(), unsolved,
                null)).isEqualTo(1);
        assertThat(mapper.countAnswers(booleanQuery("answer"), patterns("answer"), false, List.of(), unsolved))
                .isEqualTo(1);
    }

    // ===== 封禁 / 拉黑门与过滤叠加（红线：新增条件不得破坏既有排除） =====

    @Test
    void bannedAuthorExcludedEvenWhenFiltersMatch() throws SQLException {
        seedContent();
        // 板块 1 + 标题含 spring：p12（封禁作者）必须仍被排除，只剩 p10 / p13（p13 被拉黑排除则剩 p10）
        SearchFilter board1 = new SearchFilter(1L, null, null, null, null, null);
        assertThat(mapper.searchPosts(booleanQuery("spring"), patterns("spring"), false, "latest", 0, 50,
                List.of(), board1, null)).extracting(PostSearchRow::getId).containsExactly(10L, 13L);
        // 再叠加拉黑 102：只剩 p10
        assertThat(mapper.searchPosts(booleanQuery("spring"), patterns("spring"), false, "latest", 0, 50,
                List.of(102L), board1, null)).extracting(PostSearchRow::getId).containsExactly(10L);
        // 回答：封禁作者 a42 即使落在已解决问题下也被排除
        assertThat(mapper.countAnswers(booleanQuery("answer"), patterns("answer"), false, List.of(),
                new SearchFilter(null, null, null, null, null, true))).isEqualTo(1);
    }

    // ===== f=none() 与基线一致（9.3 验收第 7 条的 SQL 层证据） =====

    @Test
    void emptyFilterMatchesUnfilteredBaseline() throws SQLException {
        seedContent();
        // "post" 可见命中：p10 / p11（p12 封禁作者、p13 被拉黑口径排除）
        int baseline = mapper.countPosts(booleanQuery("post"), patterns("post"), false, List.of(102L),
                SearchFilter.none(), null);
        int noFilterObject = mapper.countPosts(booleanQuery("post"), patterns("post"), false, List.of(102L),
                new SearchFilter(null, null, null, null, null, null), null);

        assertThat(baseline).isEqualTo(noFilterObject).isEqualTo(2);
    }

    // ===== 4.3 排序白名单的真实顺序 =====

    @Test
    void hotSortOrdersPostsByHotScoreThenLatest() throws SQLException {
        seedContent();
        List<PostSearchRow> rows = mapper.searchPosts(booleanQuery("post"), patterns("post"), false, "hot",
                0, 50, List.of(102L), SearchFilter.none(), null);
        // 可见帖子 p10（热度30）/ p11（热度10）：按 hot_score 降序，与 published_at 无关
        assertThat(rows).extracting(PostSearchRow::getId).containsExactly(10L, 11L);
    }

    @Test
    void likesSortOrdersPostsByLikeCount() throws SQLException {
        seedContent();
        List<PostSearchRow> rows = mapper.searchPosts(booleanQuery("post"), patterns("post"), false, "likes",
                0, 50, List.of(102L), SearchFilter.none(), null);
        // p11 赞 20 > p10 赞 10：按 like_count 降序（p10 发布时间更晚也不影响）
        assertThat(rows).extracting(PostSearchRow::getId).containsExactly(11L, 10L);
    }

    @Test
    void answerHotSortPutsAcceptedFirstThenNetVotes() throws SQLException {
        seedContent();
        List<Long> visible = mapper.searchAnswers(booleanQuery("answer"), patterns("answer"), false, "hot",
                0, 50, List.of(), SearchFilter.none()).stream().map(row -> row.getId()).toList();
        // 可见回答：a40（已采纳，净赞15）> a41（未采纳，净赞1）；采纳优先于净赞数
        assertThat(visible).containsExactly(40L, 41L);
    }

    @Test
    void answerLikesSortByUpvoteCount() throws SQLException {
        seedContent();
        List<Long> visible = mapper.searchAnswers(booleanQuery("answer"), patterns("answer"), false, "likes",
                0, 50, List.of(), SearchFilter.none()).stream().map(row -> row.getId()).toList();
        assertThat(visible).containsExactly(40L, 41L);
    }

    // ===== 模块 C（6.x）：标签命中、外层括号不泄漏、tag_hit 排序、批量标签 =====

    @Test
    void tagMatchFindsPublishedPostWithoutAnyTextHit() throws SQLException {
        seedContent();
        // p10 打了标签「C++」但正文里没有 C++：纯文本计数为 0，标签命中后为 1（9.3 Phase 3 第 1 条）
        assertThat(mapper.countPosts(booleanQuery("C++"), patterns("C++"), false, List.of(),
                SearchFilter.none(), null)).isZero();
        assertThat(mapper.countPosts(booleanQuery("C++"), patterns("C++"), false, List.of(),
                SearchFilter.none(), 200L)).isEqualTo(1);
        assertThat(mapper.searchPosts(booleanQuery("C++"), patterns("C++"), false, "relevance", 0, 50,
                List.of(), SearchFilter.none(), 200L)).extracting(PostSearchRow::getId).containsExactly(10L);
    }

    @Test
    void tagMatchDoesNotLeakDraftHiddenBannedOrBlocked() throws SQLException {
        seedContent();
        // 同一标签下再挂 4 条不可见内容：草稿 / 隐藏 / 封禁作者 / 被拉黑作者
        Statement statement = session.getConnection().createStatement();
        statement.executeUpdate("""
                INSERT INTO t_post (id, status, author_id, board_id, title, content_md, published_at,
                                    like_count, comment_count, hot_score) VALUES
                (20, 'DRAFT', 100, 1, 'draft cpp', 'draft body', TIMESTAMP '2026-12-02 10:00:00', 0, 0, 0),
                (21, 'HIDDEN', 100, 1, 'hidden cpp', 'hidden body', TIMESTAMP '2026-12-02 11:00:00', 0, 0, 0),
                (22, 'PUBLISHED', 101, 1, 'banned cpp', 'banned body', TIMESTAMP '2026-12-02 12:00:00', 0, 0, 0),
                (23, 'PUBLISHED', 102, 1, 'blocked cpp', 'blocked body', TIMESTAMP '2026-12-02 13:00:00', 0, 0, 0)""");
        statement.executeUpdate("INSERT INTO t_post_tag (id, post_id, tag_id) VALUES "
                + "(10, 20, 200), (11, 21, 200), (12, 22, 200), (13, 23, 200)");
        statement.close();

        // 外层括号生效：OR EXISTS 不能越过 deleted / status / 封禁 / 拉黑四道门，只剩 p10
        assertThat(mapper.countPosts(booleanQuery("C++"), patterns("C++"), false, List.of(102L),
                SearchFilter.none(), 200L)).isEqualTo(1);
        assertThat(mapper.searchPosts(booleanQuery("C++"), patterns("C++"), false, "relevance", 0, 50,
                List.of(102L), SearchFilter.none(), 200L))
                .extracting(PostSearchRow::getId).containsExactly(10L);
    }

    @Test
    void tagMatchAlsoAppliesToQuestions() throws SQLException {
        seedContent();
        Statement statement = session.getConnection().createStatement();
        statement.executeUpdate("""
                INSERT INTO t_question (id, status, author_id, board_id, title, content_md, created_at,
                                        answer_count, accepted_answer_id, hot_score) VALUES
                (33, 'DRAFT', 100, 1, 'draft cpp question', 'draft body', TIMESTAMP '2026-12-02 10:00:00', 0, NULL, 0),
                (34, 'HIDDEN', 100, 1, 'hidden cpp question', 'hidden body', TIMESTAMP '2026-12-02 11:00:00', 0, NULL, 0)""");
        statement.executeUpdate("INSERT INTO t_question_tag (id, question_id, tag_id) VALUES "
                + "(10, 33, 200), (11, 34, 200)");
        statement.close();

        assertThat(mapper.countQuestions(booleanQuery("C++"), patterns("C++"), false, List.of(),
                SearchFilter.none(), null)).isZero();
        assertThat(mapper.countQuestions(booleanQuery("C++"), patterns("C++"), false, List.of(),
                SearchFilter.none(), 200L)).isEqualTo(1);
        assertThat(mapper.searchQuestions(booleanQuery("C++"), patterns("C++"), false, "relevance", 0, 50,
                List.of(), SearchFilter.none(), 200L))
                .extracting(row -> row.getId()).containsExactly(30L);
    }

    @Test
    void tagHitSortsFirstUnderRelevanceButNotUnderLatestOrHot() throws SQLException {
        seedContent();
        // p24：正文含 C++、更新、热度更高，但没有打标签「C++」（打的是 201）
        Statement statement = session.getConnection().createStatement();
        statement.executeUpdate("""
                INSERT INTO t_post (id, status, author_id, board_id, title, content_md, published_at,
                                    like_count, comment_count, hot_score) VALUES
                (24, 'PUBLISHED', 100, 1, 'cpp text only', 'notes on C++', TIMESTAMP '2026-12-05 09:00:00', 0, 0, 99)""");
        statement.executeUpdate("INSERT INTO t_post_tag (id, post_id, tag_id) VALUES (14, 24, 201)");
        statement.close();

        // relevance：标签命中是强意图信号，排在更新的纯文本命中之前（6.4）
        assertThat(mapper.searchPosts(booleanQuery("C++"), patterns("C++"), false, "relevance", 0, 50,
                List.of(), SearchFilter.none(), 200L)).extracting(PostSearchRow::getId)
                .containsExactly(10L, 24L);
        // latest / hot 不受 tag_hit 影响
        assertThat(mapper.searchPosts(booleanQuery("C++"), patterns("C++"), false, "latest", 0, 50,
                List.of(), SearchFilter.none(), 200L)).extracting(PostSearchRow::getId)
                .containsExactly(24L, 10L);
        assertThat(mapper.searchPosts(booleanQuery("C++"), patterns("C++"), false, "hot", 0, 50,
                List.of(), SearchFilter.none(), 200L)).extracting(PostSearchRow::getId)
                .containsExactly(24L, 10L);
    }

    @Test
    void selectActiveTagIdsByExactMatchResolvesNameAliasAndSkipsInactive() throws SQLException {
        seedContent();

        assertThat(mapper.selectActiveTagIdsByExactMatch("C++")).containsExactly(200L);
        // 别名命中归一到规范标签，且大小写不敏感
        assertThat(mapper.selectActiveTagIdsByExactMatch("cpp")).containsExactly(200L);
        assertThat(mapper.selectActiveTagIdsByExactMatch("CPP")).containsExactly(200L);
        // 停用标签不参与匹配（名称与别名都不行）
        assertThat(mapper.selectActiveTagIdsByExactMatch("Legacy")).isEmpty();
        assertThat(mapper.selectActiveTagIdsByExactMatch("legacy-alias")).isEmpty();
        // 整词精确：不做包含匹配
        assertThat(mapper.selectActiveTagIdsByExactMatch("Jav")).isEmpty();
        assertThat(mapper.selectActiveTagIdsByExactMatch("Java 并发")).isEmpty();
        assertThat(mapper.selectActiveTagIdsByExactMatch("java")).containsExactly(201L);
    }

    @Test
    void selectTagsByPostIdsReturnsBriefsInOneCall() throws SQLException {
        seedContent();
        Statement statement = session.getConnection().createStatement();
        statement.executeUpdate("INSERT INTO t_post_tag (id, post_id, tag_id) VALUES (15, 10, 201)");
        statement.close();

        List<SearchTagRow> rows = mapper.selectTagsByPostIds(List.of(10L, 11L));

        // 一次调用取回一页帖子的全部标签，按 post_id、tag_id 升序（6.4 禁止 N+1）
        assertThat(rows).extracting(SearchTagRow::getContentId, SearchTagRow::getTagId, SearchTagRow::getTagName)
                .containsExactly(tuple(10L, 200L, "C++"), tuple(10L, 201L, "Java"), tuple(11L, 201L, "Java"));
        assertThat(mapper.selectTagsByQuestionIds(List.of(30L)))
                .extracting(SearchTagRow::getContentId, SearchTagRow::getTagId, SearchTagRow::getTagName)
                .containsExactly(tuple(30L, 200L, "C++"));
    }

    // ===== 标签页签 / 联想的多词语义（逐词 AND、词内 name/alias 为 OR） =====

    @Test
    void tagTabMatchesEachTermAgainstNameOrAlias() throws SQLException {
        seedContent();
        seedSearchTags();

        // 单词命中名称（基线）
        assertThat(mapper.countTags(patterns("Kotlin"))).isEqualTo(1);
        // 多词全部落在名称里
        assertThat(mapper.countTags(patterns("Spring Boot"))).isEqualTo(1);
        // 词 1 命中名称、词 2 命中别名
        assertThat(mapper.countTags(patterns("Kotlin 协程"))).isEqualTo(1);
        // 词 1 命中别名、词 2 命中名称：修复前 OR 分支只认最后一个词，这条会是 0
        assertThat(mapper.countTags(patterns("协程 Kotlin"))).isEqualTo(1);
        assertThat(mapper.searchTags("协程 Kotlin", "协程 Kotlin%", patterns("协程 Kotlin"), "relevance", 0, 10))
                .extracting(TagRow::getId, TagRow::getName).containsExactly(tuple(203L, "Kotlin"));
    }

    @Test
    void tagTabKeepsAndBetweenTermsSoAliasHitCannotRescueAMissingTerm() throws SQLException {
        seedContent();
        seedSearchTags();

        // 词 2「缓存」命中 Redis 的别名，但词 1「MySQL」在名称与别名里都不存在 → 必须整条排除。
        // 修复前 `OR EXISTS(别名 LIKE 最后一个词)` 落在 foreach 外，会让这条错误地返回 1。
        assertThat(mapper.countTags(patterns("MySQL 缓存"))).isZero();
        assertThat(mapper.searchTags("MySQL 缓存", "MySQL 缓存%", patterns("MySQL 缓存"), "relevance", 0, 10))
                .isEmpty();
        // 反序同样排除（词 1 命中别名、词 2 落空）
        assertThat(mapper.countTags(patterns("缓存 MySQL"))).isZero();
        // 两个词都命中（一个走别名）时才算数
        assertThat(mapper.countTags(patterns("缓存 Redis"))).isEqualTo(1);
    }

    @Test
    void tagTabDoesNotDuplicateWhenNameAndAliasBothContainTheKeyword() throws SQLException {
        seedContent();
        seedSearchTags();

        // GraphQL 的名称与别名 graph 同时命中：EXISTS 语义下计数为 1、列表恰好 1 行（不能是 JOIN 造成的 2）
        assertThat(mapper.countTags(patterns("graph"))).isEqualTo(1);
        List<TagRow> rows = mapper.searchTags("graph", "graph%", patterns("graph"), "relevance", 0, 10);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getId()).isEqualTo(204L);
        // alias 列带出命中的别名文本，供副标题展示「别名：graph」
        assertThat(rows.get(0).getAlias()).isEqualTo("graph");
    }

    @Test
    void tagTabResolvesAliasToCanonicalTagAndSkipsInactive() throws SQLException {
        seedContent();
        seedSearchTags();

        // 别名命中返回规范标签，alias 列是命中的别名
        List<TagRow> cpp = mapper.searchTags("cpp", "cpp%", patterns("cpp"), "relevance", 0, 10);
        assertThat(cpp).extracting(TagRow::getId, TagRow::getName, TagRow::getAlias)
                .containsExactly(tuple(200L, "C++", "cpp"));
        // 名称命中且没有任何别名命中时 alias 为 null
        List<TagRow> java = mapper.searchTags("Java", "Java%", patterns("Java"), "relevance", 0, 10);
        assertThat(java).extracting(TagRow::getId, TagRow::getAlias).containsExactly(tuple(201L, null));
        // 停用标签的名称与别名都不出现在页签里
        assertThat(mapper.countTags(patterns("Legacy"))).isZero();
        assertThat(mapper.countTags(patterns("legacy-alias"))).isZero();
    }

    @Test
    void suggestTagsMatchesTheWholePhraseInsteadOfSplittingIntoTerms() throws SQLException {
        seedContent();
        seedSearchTags();

        // 联想只接收一个 pattern（整串短语），与页签的逐词 AND 是两种口径：
        // 词 1 命中名称、词 2 命中别名的多词输入在页签里有结果，在联想里没有（刻意保留，不是回归）
        assertThat(mapper.countTags(patterns("协程 Kotlin"))).isEqualTo(1);
        assertThat(mapper.suggestTags("协程 Kotlin", "协程 Kotlin%",
                SearchQueryNormalizer.containsPattern(SearchQueryNormalizer.joined(
                        SearchQueryNormalizer.terms("协程 Kotlin"))), 10)).isEmpty();

        // 整串短语命中别名时，返回规范标签并带出别名文本
        List<TagRow> byAlias = mapper.suggestTags("cpp", "cpp%",
                SearchQueryNormalizer.containsPattern("cpp"), 10);
        assertThat(byAlias).extracting(TagRow::getId, TagRow::getName, TagRow::getAlias)
                .containsExactly(tuple(200L, "C++", "cpp"));
        // 名称与别名同时命中仍只有 1 行（EXISTS 而非 JOIN）
        assertThat(mapper.suggestTags("graph", "graph%", SearchQueryNormalizer.containsPattern("graph"), 10))
                .hasSize(1);
        // 停用标签不出现在联想里
        assertThat(mapper.suggestTags("Legacy", "Legacy%", SearchQueryNormalizer.containsPattern("Legacy"), 10))
                .isEmpty();
    }
}

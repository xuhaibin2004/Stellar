package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.query.QuestionListQuery;
import com.stellarloft.content.entity.Answer;
import com.stellarloft.content.entity.Comment;
import com.stellarloft.content.entity.Post;
import com.stellarloft.content.entity.Question;
import com.stellarloft.content.map.AnswerMapper;
import com.stellarloft.content.map.AnswerVoteMapper;
import com.stellarloft.content.map.FavoritePostQueryMapper;
import com.stellarloft.content.map.PostFavoriteMapper;
import com.stellarloft.content.map.PostLikeMapper;
import com.stellarloft.content.map.PostMapper;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.map.QuestionMapper;
import com.stellarloft.content.map.QuestionTagMapper;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.service.PostViewService;
import com.stellarloft.content.service.QuestionService;
import com.stellarloft.content.service.QuestionViewService;
import com.stellarloft.content.service.TagFollowService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.vo.QuestionRef;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 内容列表 / 我的收藏夹的 P1 读隔离回归。
 *
 * <p>列表侧重点在 Wrapper 条件与 authorId 短路；收藏夹另有一条真实 SQL 测试，
 * 因为 {@code <foreach>} 与分页 count 必须同时排除互黑作者，Mockito 无法覆盖。
 */
class ContentListAndFavoriteBlockVisibilityTest {

    private static final long VIEWER = 7L;
    private static final long BLOCKED = 99L;

    /**
     * Wrapper 拼接依赖 MyBatis-Plus 的实体元数据缓存。本类会单独运行（surefire 顺序不保证），
     * 不能依赖其他测试类提前初始化 Post / Question / Answer / Comment。
     */
    @BeforeAll
    static void initEntityMetadata() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Post.class);
        TableInfoHelper.initTableInfo(assistant, Question.class);
        TableInfoHelper.initTableInfo(assistant, Answer.class);
        TableInfoHelper.initTableInfo(assistant, Comment.class);
    }

    @Test
    void postListFiltersBlockedAuthorsAndShortCircuitsAuthorProbe() {
        PostMapper postMapper = mock(PostMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.listBlockedRelationIds(VIEWER)).thenReturn(List.of(BLOCKED));
        when(postMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<Post> page = inv.getArgument(0);
            page.setRecords(List.of());
            return page;
        });
        PostServiceImpl service = new PostServiceImpl(postMapper, mock(PostTagMapper.class),
                mock(BoardService.class), mock(TagService.class), mock(TagFollowService.class), userFacade,
                mock(PostViewService.class), mock(SensitiveContentGuard.class), mock(ReviewPolicy.class),
                mock(MentionService.class), mock(ApplicationEventPublisher.class),
                mock(TransactionTemplate.class), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class));

        service.pagePublished(1, 10, null, null, null, null, "latest", false, VIEWER);

        ArgumentCaptor<Wrapper<Post>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(postMapper).selectPage(any(), captor.capture());
        assertBlockedClause(captor.getValue(), BLOCKED);

        var empty = service.pagePublished(1, 10, null, null, BLOCKED, null, "latest", false, VIEWER);
        assertThat(empty.list()).isEmpty();
        assertThat(empty.total()).isZero();
        verify(postMapper, times(1)).selectPage(any(), any());
    }

    @Test
    void questionListFiltersBlockedAuthorsAndShortCircuitsAuthorProbe() {
        QuestionMapper questionMapper = mock(QuestionMapper.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.listBlockedRelationIds(VIEWER)).thenReturn(List.of(BLOCKED));
        when(questionMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<Question> page = inv.getArgument(0);
            page.setRecords(List.of());
            return page;
        });
        QuestionServiceImpl service = new QuestionServiceImpl(questionMapper,
                mock(QuestionTagMapper.class), mock(AnswerMapper.class), mock(BoardService.class),
                mock(TagService.class), mock(TagFollowService.class), userFacade,
                mock(QuestionViewService.class),
                mock(SensitiveContentGuard.class), mock(ReviewPolicy.class), mock(MentionService.class),
                mock(ApplicationEventPublisher.class), mock(TransactionTemplate.class),
                mock(ContentQuotaService.class), mock(ContentCascadeDeleteService.class));

        service.pagePublished(query(null));

        ArgumentCaptor<Wrapper<Question>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(questionMapper).selectPage(any(), captor.capture());
        assertBlockedClause(captor.getValue(), BLOCKED);

        var empty = service.pagePublished(query(BLOCKED));
        assertThat(empty.list()).isEmpty();
        assertThat(empty.total()).isZero();
        verify(questionMapper, times(1)).selectPage(any(), any());
    }

    @Test
    void postListTagIdFilterUsesParameterizedExists() {
        // 治理文档 4.5：tagId 过滤改为参数绑定的 EXISTS，热标签不再把上万关联 ID 拉进内存再 IN
        PostMapper postMapper = mock(PostMapper.class);
        PostTagMapper postTagMapper = mock(PostTagMapper.class);
        TagService tagService = mock(TagService.class);
        when(tagService.requireById(5L)).thenReturn(mock(com.stellarloft.content.entity.Tag.class));
        when(postMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<Post> page = inv.getArgument(0);
            page.setRecords(List.of());
            return page;
        });
        PostServiceImpl service = new PostServiceImpl(postMapper, postTagMapper, mock(BoardService.class),
                tagService, mock(TagFollowService.class), mock(UserFacade.class),
                mock(PostViewService.class), mock(SensitiveContentGuard.class),
                mock(ReviewPolicy.class), mock(MentionService.class), mock(ApplicationEventPublisher.class),
                mock(TransactionTemplate.class), mock(ContentQuotaService.class),
                mock(ContentCascadeDeleteService.class));

        service.pagePublished(1, 10, null, 5L, null, null, "latest", false, null);

        ArgumentCaptor<Wrapper<Post>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(postMapper).selectPage(any(), captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("EXISTS (SELECT 1 FROM t_post_tag pt");
        // {0} 占位符走预编译参数：绑定值里必须包含 tagId
        AbstractWrapper<?, ?, ?> wrapper = (AbstractWrapper<?, ?, ?>) captor.getValue();
        assertThat(wrapper.getParamNameValuePairs()).containsValue(5L);
        // 内存 IN 路径已移除
        verify(postTagMapper, never()).selectList(any());
    }

    @Test
    void questionListTagIdFilterUsesParameterizedExists() {
        QuestionMapper questionMapper = mock(QuestionMapper.class);
        QuestionTagMapper questionTagMapper = mock(QuestionTagMapper.class);
        TagService tagService = mock(TagService.class);
        when(tagService.requireById(6L)).thenReturn(mock(com.stellarloft.content.entity.Tag.class));
        when(questionMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<Question> page = inv.getArgument(0);
            page.setRecords(List.of());
            return page;
        });
        QuestionServiceImpl service = new QuestionServiceImpl(questionMapper,
                questionTagMapper, mock(AnswerMapper.class), mock(BoardService.class),
                tagService, mock(TagFollowService.class), mock(UserFacade.class),
                mock(QuestionViewService.class),
                mock(SensitiveContentGuard.class), mock(ReviewPolicy.class), mock(MentionService.class),
                mock(ApplicationEventPublisher.class), mock(TransactionTemplate.class),
                mock(ContentQuotaService.class), mock(ContentCascadeDeleteService.class));

        service.pagePublished(new QuestionListQuery(1, 10, null, 6L, null, null, "latest",
                null, null, false, false, null));

        ArgumentCaptor<Wrapper<Question>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(questionMapper).selectPage(any(), captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("EXISTS (SELECT 1 FROM t_question_tag qt");
        AbstractWrapper<?, ?, ?> wrapper = (AbstractWrapper<?, ?, ?>) captor.getValue();
        assertThat(wrapper.getParamNameValuePairs()).containsValue(6L);
        verify(questionTagMapper, never()).selectList(any());
    }

    @Test
    void answerListFiltersBlockedAuthors() {
        AnswerMapper answerMapper = mock(AnswerMapper.class);
        QuestionService questionService = mock(QuestionService.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.listBlockedRelationIds(VIEWER)).thenReturn(List.of(BLOCKED));
        when(questionService.requirePublishedRef(21L, VIEWER))
                .thenReturn(new QuestionRef(21L, 3L, "q", false));
        when(answerMapper.selectPage(any(), any())).thenAnswer(inv -> {
            Page<Answer> page = inv.getArgument(0);
            page.setRecords(List.of());
            return page;
        });
        AnswerServiceImpl service = new AnswerServiceImpl(answerMapper, mock(QuestionMapper.class),
                mock(AnswerVoteMapper.class), questionService, mock(BoardService.class), userFacade,
                mock(ApplicationEventPublisher.class), mock(SensitiveContentGuard.class),
                mock(ReviewPolicy.class), mock(MentionService.class), mock(TransactionTemplate.class),
                mock(ContentQuotaService.class), mock(ContentCascadeDeleteService.class),
                mock(ContentBlockGuard.class));

        service.pageByQuestionForViewer(21L, 1, 10, "newest", VIEWER);

        ArgumentCaptor<Wrapper<Answer>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(answerMapper).selectPage(any(), captor.capture());
        assertBlockedClause(captor.getValue(), BLOCKED);
    }

    @Test
    void myFavoritesPassesBlockedIdsToQueryMapper() {
        FavoritePostQueryMapper favoriteMapper = mock(FavoritePostQueryMapper.class);
        PostService postService = mock(PostService.class);
        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.listBlockedRelationIds(VIEWER)).thenReturn(List.of(BLOCKED));
        when(postService.listItemsByIds(any())).thenReturn(List.of());
        when(favoriteMapper.selectFavoritePostIds(any(), any(), any())).thenAnswer(inv -> {
            Page<Long> page = inv.getArgument(0);
            page.setRecords(List.of());
            return page;
        });
        InteractionServiceImpl service = new InteractionServiceImpl(mock(PostLikeMapper.class),
                mock(PostFavoriteMapper.class), favoriteMapper, postService, userFacade,
                mock(ApplicationEventPublisher.class), mock(org.springframework.transaction.PlatformTransactionManager.class),
                mock(ContentBlockGuard.class));

        service.pageMyFavorites(VIEWER, 1, 10);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
        verify(favoriteMapper).selectFavoritePostIds(any(), eq(VIEWER), captor.capture());
        assertThat(captor.getValue()).containsExactly(BLOCKED);
    }

    @Test
    void favoriteSqlFiltersBlockedAuthorsAndKeepsTotalConsistent() throws Exception {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:favorite_block_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        createSchema(dataSource);
        for (long userId = 10L; userId <= 14L; userId++) {
            execute(dataSource, "INSERT INTO t_content_user_projection (user_id, status, deleted) VALUES ("
                    + userId + ", 'ACTIVE', 0)");
            execute(dataSource, "INSERT INTO t_post (id, author_id, status, deleted) VALUES ("
                    + (100L + userId) + ", " + userId + ", 'PUBLISHED', 0)");
        }
        // 5 条收藏：作者 13 / 14 被查看者拉黑
        for (long userId = 10L; userId <= 14L; userId++) {
            execute(dataSource, "INSERT INTO t_post_favorite (id, user_id, post_id, created_at) VALUES ("
                    + (1000L + userId) + ", 1, " + (100L + userId)
                    + ", TIMESTAMP '2026-01-01 00:00:00')");
        }

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        configuration.addInterceptor(interceptor);
        configuration.addMapper(FavoritePostQueryMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);

        try (SqlSession session = factory.openSession(true)) {
            FavoritePostQueryMapper mapper = session.getMapper(FavoritePostQueryMapper.class);

            IPage<Long> first = mapper.selectFavoritePostIds(new Page<>(1, 2), 1L, List.of(13L, 14L));
            assertThat(first.getTotal()).isEqualTo(3);
            assertThat(first.getRecords()).hasSize(2).doesNotContain(113L, 114L);

            IPage<Long> second = mapper.selectFavoritePostIds(new Page<>(2, 2), 1L, List.of(13L, 14L));
            assertThat(second.getTotal()).isEqualTo(3);
            assertThat(second.getRecords()).hasSize(1).doesNotContain(113L, 114L);

            IPage<Long> unfiltered = mapper.selectFavoritePostIds(new Page<>(1, 10), 1L, List.of());
            assertThat(unfiltered.getTotal()).isEqualTo(5);
            assertThat(unfiltered.getRecords()).hasSize(5);
        }
    }

    private static QuestionListQuery query(Long authorId) {
        return new QuestionListQuery(1, 10, null, null, authorId, null, "latest",
                null, null, false, false, VIEWER);
    }

    private static void assertBlockedClause(Wrapper<?> wrapper, long blockedId) {
        assertThat(wrapper.getSqlSegment()).contains("author_id NOT IN");
        if (wrapper instanceof AbstractWrapper<?, ?, ?> abstractWrapper) {
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) abstractWrapper.getParamNameValuePairs();
            assertThat(params).containsValue(blockedId);
        } else {
            throw new AssertionError("expected an AbstractWrapper, got " + wrapper.getClass());
        }
    }

    private static void createSchema(DataSource dataSource) throws Exception {
        execute(dataSource, "CREATE TABLE t_content_user_projection (user_id BIGINT PRIMARY KEY, "
                + "status VARCHAR(16) NOT NULL, deleted TINYINT NOT NULL DEFAULT 0)");
        execute(dataSource, "CREATE TABLE t_post (id BIGINT PRIMARY KEY, author_id BIGINT NOT NULL, "
                + "status VARCHAR(16) NOT NULL, deleted INT NOT NULL DEFAULT 0)");
        execute(dataSource, "CREATE TABLE t_post_favorite (id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL, "
                + "post_id BIGINT NOT NULL, created_at TIMESTAMP NULL)");
    }

    private static void execute(DataSource dataSource, String sql) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}

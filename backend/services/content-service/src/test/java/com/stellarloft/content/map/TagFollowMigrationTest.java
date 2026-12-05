package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.config.TagProperties;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.entity.TagFollow;
import com.stellarloft.content.service.impl.TagFollowServiceImpl;
import com.stellarloft.content.service.impl.TagServiceImpl;
import com.stellarloft.content.vo.TagFollowResponse;
import com.stellarloft.content.vo.TagResponse;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * V52 标签关注迁移的 <b>真实 SQL</b> 回归（H2 {@code MODE=MySQL} + 真实 MyBatis）。
 *
 * <p>建表 = V51 之后的 {@code t_tag} 列集，随后<b>直接从 classpath 读取并执行
 * {@code db/migration-legacy/V52__tag_follow.sql}</b>：迁移脚本的 DDL 本身也在 H2 上跑一遍，
 * 不维护手抄副本，因此脚本改动不会被测试漏掉。
 *
 * <p>覆盖 9.3「Phase 4」验收里 Mockito 覆盖不到的语义：唯一键幂等、停用标签不参与关注流但仍在
 * 「我的关注」里、关注人数增量与 COUNT 重算、合并时关注关系迁移到目标标签。
 */
class TagFollowMigrationTest {

    private static final String V52_SCRIPT = "db/migration-legacy/V52__tag_follow.sql";

    private SqlSessionFactory factory;
    private SqlSession session;
    private TagMapper tagMapper;
    private TagAliasMapper tagAliasMapper;
    private TagFollowMapper tagFollowMapper;
    private TagServiceImpl tagService;
    private TagFollowServiceImpl followService;

    @BeforeEach
    void setUp() throws Exception {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:tag-follow-" + System.nanoTime()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
                "sa", "");
        createPreV52Schema(dataSource);
        applyMigration(dataSource, V52_SCRIPT);
        Environment environment = new Environment("test", new JdbcTransactionFactory(), dataSource);
        MybatisConfiguration configuration = new MybatisConfiguration(environment);
        configuration.setMapUnderscoreToCamelCase(true);
        // 手工装配（非 Spring 容器）必须显式补上雪花 ID 生成器（MP insert 的 @TableId 要用）
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        configuration.addMapper(TagMapper.class);
        configuration.addMapper(TagAliasMapper.class);
        configuration.addMapper(TagFollowMapper.class);
        factory = new MybatisSqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        tagMapper = session.getMapper(TagMapper.class);
        tagAliasMapper = session.getMapper(TagAliasMapper.class);
        tagFollowMapper = session.getMapper(TagFollowMapper.class);
        tagService = new TagServiceImpl(tagMapper, tagAliasMapper, tagFollowMapper,
                mock(PostTagMapper.class), mock(JsonCache.class),
                new SensitiveContentGuard(new SensitiveWordMatcher(null)), new TagProperties());
        followService = new TagFollowServiceImpl(tagFollowMapper, tagService, mock(UserFacade.class));
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    // ===== 迁移本身 =====

    @Test
    void migrationAddsFollowerCountAndCreatesFollowTable() {
        Tag java = tagMapper.selectById(1L);

        assertThat(java.getFollowerCount()).isZero();
        assertThat(tagFollowMapper.selectTagIdsByUserForUpdate(7L)).isEmpty();
        assertThat(tagFollowMapper.countByUserId(7L)).isZero();
    }

    @Test
    void followUniqueKeyIsEnforcedPerUserAndTag() {
        tagFollowMapper.insert(relation(1L, 7L, 1L));

        // 手工装配的 SqlSession 没有 Spring 的异常翻译，原始 23505 会包成 PersistenceException
        assertThatThrownBy(() -> tagFollowMapper.insert(relation(2L, 7L, 1L)))
                .hasRootCauseInstanceOf(SQLIntegrityConstraintViolationException.class);
        // 不同用户可以关注同一个标签
        tagFollowMapper.insert(relation(3L, 8L, 1L));
        assertThat(tagFollowMapper.countByUserAndTag(8L, 1L)).isEqualTo(1);
    }

    // ===== 写路径：幂等 / 计数 / 上限 / 停用 =====

    @Test
    void followIsIdempotentAndNeverDriftsFollowerCount() {
        TagFollowResponse first = followService.follow(7L, 1L);
        TagFollowResponse again = followService.follow(7L, 1L);

        assertThat(first.following()).isTrue();
        assertThat(first.followerCount()).isEqualTo(1);
        assertThat(again.following()).isTrue();
        assertThat(again.followerCount()).isEqualTo(1);
        assertThat(tagMapper.selectById(1L).getFollowerCount()).isEqualTo(1);
    }

    @Test
    void unfollowIsIdempotentAndNeverGoesBelowZero() {
        followService.follow(7L, 1L);

        TagFollowResponse first = followService.unfollow(7L, 1L);
        TagFollowResponse again = followService.unfollow(7L, 1L);

        assertThat(first.following()).isFalse();
        assertThat(first.followerCount()).isZero();
        assertThat(again.followerCount()).isZero();
        assertThat(tagMapper.selectById(1L).getFollowerCount()).isZero();
    }

    @Test
    void unfollowOfMissingTagStillSucceeds() {
        TagFollowResponse response = followService.unfollow(7L, 999L);

        assertThat(response.following()).isFalse();
        assertThat(response.followerCount()).isZero();
    }

    @Test
    void deactivatedTagCannotBeFollowedButCanStillBeUnfollowed() {
        followService.follow(7L, 1L);
        tagService.setActive(1L, false);

        assertThatThrownBy(() -> followService.follow(8L, 1L))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getErrorCode())
                        .isEqualTo(ErrorCode.STATE_NOT_ALLOWED));
        // 已停用标签仍要能取关，否则用户永远清不掉这条关注
        assertThat(followService.unfollow(7L, 1L).following()).isFalse();
    }

    @Test
    void the101stFollowIsRejectedButReFollowingAnExistingOneIsNot() throws SQLException {
        for (int i = 0; i < TagFollow.MAX_FOLLOWING; i++) {
            long tagId = 100L + i;
            session.getConnection().createStatement().executeUpdate(
                    "INSERT INTO t_tag (id, name) VALUES (%d, 'tag-%d')".formatted(tagId, tagId));
            tagFollowMapper.insert(relation(1000L + i, 7L, tagId));
        }

        // 已关注的标签：满额也返回成功（幂等优先于上限判定，否则重复点击会误报超限）
        assertThat(followService.follow(7L, 100L).following()).isTrue();
        // 新标签：第 101 个
        session.getConnection().createStatement().executeUpdate(
                "INSERT INTO t_tag (id, name) VALUES (900, 'overflow')");
        assertThatThrownBy(() -> followService.follow(7L, 900L))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("最多关注 " + TagFollow.MAX_FOLLOWING);
        assertThat(tagFollowMapper.countByUserAndTag(7L, 900L)).isZero();
    }

    // ===== 读路径：关注流只取启用、我的关注含停用 =====

    @Test
    void followingFeedOnlyResolvesActiveTags() {
        followService.follow(7L, 1L);
        followService.follow(7L, 2L);
        tagService.setActive(2L, false);

        assertThat(followService.followingActiveTagIds(7L)).containsExactly(1L);
        // 游客不发 SQL，直接空列表
        assertThat(followService.followingActiveTagIds(null)).isEmpty();
    }

    @Test
    void myFollowingListKeepsDeactivatedTagsAndMarksFollowingTrue() {
        followService.follow(7L, 1L);
        followService.follow(7L, 2L);
        tagService.setActive(1L, false);

        PageResult<TagResponse> page = followService.pageFollowing(7L, 1, 20);

        // 按关注时间倒序（同一秒内由 ID 倒序兜底）：先关注的 1 在后
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.list()).extracting(TagResponse::id).containsExactly(2L, 1L);
        assertThat(page.list()).allSatisfy(item -> assertThat(item.following()).isTrue());
        assertThat(page.list()).filteredOn(item -> item.id().equals(1L))
                .singleElement()
                .satisfies(item -> assertThat(item.active()).isFalse());
    }

    @Test
    void myFollowingListIsEmptyForUnknownUser() {
        PageResult<TagResponse> page = followService.pageFollowing(999L, 1, 20);

        assertThat(page.list()).isEmpty();
        assertThat(page.total()).isZero();
    }

    @Test
    void tagDetailEchoesFollowingOnlyForLoggedInViewers() {
        followService.follow(7L, 1L);

        assertThat(tagService.getById(1L, 7L).following()).isTrue();
        assertThat(tagService.getById(1L, 8L).following()).isFalse();
        // 游客不查关注表，following 为 null（前端据此隐藏关注按钮）
        assertThat(tagService.getById(1L, null).following()).isNull();
        assertThat(tagService.getById(1L).following()).isNull();
    }

    // ===== 合并 / 删除的联动 =====

    @Test
    void mergeMovesFollowersToTargetAndRecountsInsteadOfAddingUp() {
        // 用户 7 同时关注源与目标（去重），用户 8 只关注源，用户 9 只关注目标
        followService.follow(7L, 1L);
        followService.follow(7L, 2L);
        followService.follow(8L, 1L);
        followService.follow(9L, 2L);

        tagService.merge(1L, 2L);

        assertThat(tagMapper.selectById(1L)).isNull();
        assertThat(tagFollowMapper.selectUserIdsByTag(2L)).containsExactly(7L, 8L, 9L);
        // 增量累加会得到 4，COUNT 重算必须得到 3
        assertThat(tagMapper.selectById(2L).getFollowerCount()).isEqualTo(3);
    }

    @Test
    void deletingEmptyTagRemovesItsFollowRows() throws SQLException {
        session.getConnection().createStatement().executeUpdate(
                "INSERT INTO t_tag (id, name) VALUES (3, 'unused')");
        followService.follow(7L, 3L);

        tagService.deleteIfEmpty(3L);

        assertThat(tagMapper.selectById(3L)).isNull();
        assertThat(tagFollowMapper.countByUserAndTag(7L, 3L)).isZero();
    }

    // ===== 计数维护的 SQL 本身 =====

    @Test
    void recountUsesCountInsteadOfIncrement() {
        tagFollowMapper.insert(relation(1L, 7L, 1L));
        tagFollowMapper.insert(relation(2L, 8L, 1L));
        tagMapper.adjustFollowerCount(1L, 1);

        // 历史漂移：列上是 1，真实关注关系有 2 条
        tagMapper.recountFollowerCount(1L);

        assertThat(tagMapper.selectById(1L).getFollowerCount()).isEqualTo(2);
        // 原子调整不会掉到负数
        tagMapper.adjustFollowerCount(1L, -10);
        assertThat(tagMapper.selectById(1L).getFollowerCount()).isZero();
    }

    // ===== 夹具 =====

    /** V51 之后的 t_tag 列集（不含 V52 的 follower_count）+ 合并要用的关联表 */
    private static void createPreV52Schema(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE t_tag (
                        id BIGINT NOT NULL,
                        name VARCHAR_IGNORECASE(20) NOT NULL,
                        post_count INT NOT NULL DEFAULT 0,
                        question_count INT NOT NULL DEFAULT 0,
                        is_active TINYINT NOT NULL DEFAULT 1,
                        description VARCHAR(200) NULL,
                        created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        PRIMARY KEY (id),
                        UNIQUE KEY uk_name (name)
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
            statement.execute("""
                    CREATE TABLE t_post (
                        id BIGINT PRIMARY KEY, deleted INT NOT NULL DEFAULT 0, status VARCHAR(20) NOT NULL
                    )""");
            statement.execute("""
                    CREATE TABLE t_question (
                        id BIGINT PRIMARY KEY, deleted INT NOT NULL DEFAULT 0, status VARCHAR(20) NOT NULL
                    )""");
            statement.execute("""
                    CREATE TABLE t_post_tag (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL, tag_id BIGINT NOT NULL)""");
            statement.execute("""
                    CREATE TABLE t_question_tag (id BIGINT PRIMARY KEY, question_id BIGINT NOT NULL,
                        tag_id BIGINT NOT NULL)""");
            statement.executeUpdate("INSERT INTO t_tag (id, name) VALUES (1, 'java')");
            statement.executeUpdate("INSERT INTO t_tag (id, name) VALUES (2, 'kotlin')");
        }
    }

    /** 直接执行迁移脚本（剥掉 {@code --} 注释后按分号切分），保证测试与脚本不会漂移 */
    private static void applyMigration(DataSource dataSource, String classpathLocation) throws Exception {
        String script = new String(new ClassPathResource(classpathLocation).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        StringBuilder cleaned = new StringBuilder(script.length());
        for (String line : script.split("\n")) {
            if (line.trim().startsWith("--")) {
                continue;
            }
            cleaned.append(line).append('\n');
        }
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            for (String sql : cleaned.toString().split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql);
                }
            }
        }
    }

    private static TagFollow relation(Long id, Long userId, Long tagId) {
        TagFollow follow = new TagFollow();
        follow.setId(id);
        follow.setUserId(userId);
        follow.setTagId(tagId);
        return follow;
    }
}

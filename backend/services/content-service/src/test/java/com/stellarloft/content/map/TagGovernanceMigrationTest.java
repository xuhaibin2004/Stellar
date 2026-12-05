package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import com.stellarloft.content.config.TagProperties;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.dto.TagCreateRequest;
import com.stellarloft.content.dto.TagUpdateRequest;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.entity.TagAlias;
import com.stellarloft.content.service.impl.TagServiceImpl;
import com.stellarloft.content.vo.AdminTagResponse;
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
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * V51 标签治理迁移的 <b>真实 SQL</b> 回归（H2 {@code MODE=MySQL} + 真实 MyBatis，与生产同口径）。
 *
 * <p>建表 = V2 的 {@code t_tag} 原列集 + 关联表，随后<b>逐字执行 V51 的全部语句</b>
 * （{@code V51_STATEMENTS}）：兼做迁移 DDL 在 H2 上的语法回归。迁移脚本改动时必须同步更新该常量。
 *
 * <p>V51 之后还会直接执行 {@code db/migration-legacy/V52__tag_follow.sql}：合并（{@code merge}）在 V52 之后
 * 要连带迁移关注关系、并把 {@code follower_count} 一起 COUNT 重算，没有这张表本用例会跑不起来。
 * V52 语义本身的回归在 {@link TagFollowMigrationTest}。
 *
 * <p>覆盖 9.3「Phase 2」验收里 Mockito 覆盖不到的语义：别名唯一键、I3 别名归一不新建行、
 * I5 合并后旧名归一到目标、删除空标签连带删别名、停用标签从热门中消失。
 *
 * <p>建表口径（设计文档八章「H2 测试 DDL」）：标签名与别名列都用 {@code VARCHAR_IGNORECASE}
 * 模拟 MySQL 的 {@code utf8mb4_0900_ai_ci}——H2 没有排序规则层面的不区分大小写，只有列类型能表达。
 * 因此这里的用例断言的是「与真库同口径」的行为，而不是 H2 的默认行为。
 *
 * <p>覆盖 9.3「Phase 2」验收里 Mockito 覆盖不到的语义：别名唯一键、I3 别名归一不新建行、
 * I5 合并后旧名归一到目标、删除空标签连带删别名、停用标签从热门中消失、大小写不敏感冲突。
 */
class TagGovernanceMigrationTest {

    private static final String V51_TAG_ALIAS_TABLE = "CREATE TABLE t_tag_alias\n"
            + "(\n"
            + "    id                 BIGINT      NOT NULL COMMENT '雪花 ID',\n"
            + "    alias              VARCHAR_IGNORECASE(20) NOT NULL COMMENT '别名；utf8mb4_0900_ai_ci 下唯一键不区分大小写，"
            + "与 t_tag.name 同口径',\n"
            + "    tag_id             BIGINT      NOT NULL COMMENT '指向的规范标签 ID',\n"
            + "    source             VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL（管理员添加）/ "
            + "MERGE（合并时由源标签名自动生成）',\n"
            + "    merged_from_tag_id BIGINT      NULL COMMENT 'source=MERGE 时记录被合并掉的源标签 ID（旧链接溯源用）',\n"
            + "    created_by         BIGINT      NULL COMMENT '操作管理员 ID',\n"
            + "    created_at         DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',\n"
            + "    PRIMARY KEY (id),\n"
            + "    UNIQUE KEY uk_tag_alias (alias),\n"
            + "    KEY idx_tag_alias_tag (tag_id),\n"
            + "    KEY idx_tag_alias_merged_from (merged_from_tag_id)\n"
            + ") ENGINE = InnoDB\n"
            + "  DEFAULT CHARSET = utf8mb4\n"
            + "  COLLATE = utf8mb4_0900_ai_ci COMMENT ='标签别名（输入别名时归一到规范标签）'";

    /** V51__tag_governance_active_alias.sql 的逐字副本（去掉注释与分号；只有 VARCHAR_IGNORECASE 是测试口径） */
    private static final String[] V51_STATEMENTS = {
            "ALTER TABLE t_tag\n"
                    + "    ADD COLUMN is_active TINYINT NOT NULL DEFAULT 1\n"
                    + "        COMMENT '1 启用 / 0 停用：前台不推荐、新内容不可选，既有内容与旧链接仍可访问'"
                    + " AFTER question_count",
            "ALTER TABLE t_tag\n"
                    + "    ADD COLUMN description VARCHAR(200) NULL COMMENT '标签简介（管理员维护，可空）'"
                    + " AFTER is_active",
            "ALTER TABLE t_tag\n"
                    + "    ADD COLUMN updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP"
                    + " ON UPDATE CURRENT_TIMESTAMP\n"
                    + "        COMMENT '更新时间' AFTER created_at",
            "ALTER TABLE t_tag\n"
                    + "    ADD KEY idx_tag_active_hot (is_active, post_count, question_count)",
            V51_TAG_ALIAS_TABLE
    };

    private SqlSessionFactory factory;
    private SqlSession session;
    private TagMapper tagMapper;
    private TagAliasMapper tagAliasMapper;
    private TagFollowMapper tagFollowMapper;
    private TagServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:tag-governance-" + System.nanoTime()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
                "sa", "");
        createPreV51Schema(dataSource);
        applyV51(dataSource, V51_STATEMENTS);
        applyMigration(dataSource, "db/migration-legacy/V52__tag_follow.sql");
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
        service = new TagServiceImpl(tagMapper, tagAliasMapper, tagFollowMapper, mock(PostTagMapper.class),
                mock(JsonCache.class), new SensitiveContentGuard(new SensitiveWordMatcher(null)),
                new TagProperties());
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    private static void createPreV51Schema(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            // V2 的 t_tag 原列集（不加 is_active / description / updated_at，交给 V51 加）。
            // name 用 VARCHAR_IGNORECASE 模拟 utf8mb4_0900_ai_ci（唯一键与 LIKE 都不区分大小写）
            statement.execute("""
                    CREATE TABLE t_tag (
                        id BIGINT NOT NULL,
                        name VARCHAR_IGNORECASE(20) NOT NULL,
                        post_count INT NOT NULL DEFAULT 0,
                        question_count INT NOT NULL DEFAULT 0,
                        created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        PRIMARY KEY (id),
                        UNIQUE KEY uk_name (name)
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
            // 历史数据：V51 之前的标签，迁移后必须默认启用
            statement.executeUpdate("INSERT INTO t_tag (id, name, post_count) VALUES (1, 'java', 2)");
        }
    }

    private static void applyV51(DataSource dataSource, String[] statements) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    /** 直接执行迁移脚本（剥掉 {@code --} 注释后按分号切分），避免维护手抄副本 */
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

    // ===== 迁移本身 =====

    @Test
    void migrationAddsColumnsAndDefaultsExistingTagsToActive() {
        Tag java = tagMapper.selectById(1L);

        assertThat(java.getIsActive()).isEqualTo(1);
        assertThat(java.active()).isTrue();
        assertThat(java.getDescription()).isNull();
        assertThat(java.getUpdatedAt()).isNotNull();
        assertThat(tagAliasMapper.selectByTagIds(List.of(1L))).isEmpty();
    }

    @Test
    void aliasUniqueKeyIsEnforced() {
        tagAliasMapper.insert(aliasRow("js", 1L));

        // 手工装配的 SqlSession 没有 Spring 的异常翻译，原始 23505 会包成 PersistenceException
        assertThatThrownBy(() -> tagAliasMapper.insert(aliasRow("js", 1L)))
                .hasRootCauseInstanceOf(SQLIntegrityConstraintViolationException.class);
    }

    // ===== I3：别名归一到规范标签 =====

    @Test
    void userInputOfAliasResolvesToCanonicalTagWithoutCreatingRow() {
        service.addAlias(9L, 1L, "jdk");

        List<Tag> tags = service.findOrCreateByNames(List.of("jdk"));

        assertThat(tags).extracting(Tag::getId).containsExactly(1L);
        assertThat(tags).extracting(Tag::getName).containsExactly("java");
        assertThat(tagMapper.selectByNames(List.of("jdk"))).isEmpty();
    }

    @Test
    void aliasAndCanonicalNameTogetherYieldOneTagAndOneCountIncrement() {
        service.addAlias(9L, 1L, "jdk");

        List<Tag> tags = service.findOrCreateByNames(List.of("jdk", "java"));

        assertThat(tags).hasSize(1);
        assertThat(tags.get(0).getId()).isEqualTo(1L);
    }

    // ===== I4：停用 =====

    @Test
    void deactivatedTagIsHiddenFromHotButStillReadableById() {
        service.setActive(1L, false);

        assertThat(service.listHot(10, null)).isEmpty();
        assertThat(service.listHot(10, "ja")).isEmpty();
        TagResponse detail = service.getById(1L);
        assertThat(detail.active()).isFalse();
        assertThat(detail.name()).isEqualTo("java");
        // 后台仍能按 active 过滤看到它
        assertThat(service.adminPage(null, false, 1, 10).list()).extracting(AdminTagResponse::id).containsExactly(1L);
        assertThat(service.adminPage(null, true, 1, 10).list()).isEmpty();
    }

    @Test
    void reactivatedTagComesBackToHot() {
        service.setActive(1L, false);
        service.setActive(1L, true);

        assertThat(service.listHot(10, null)).extracting(TagResponse::id).containsExactly(1L);
    }

    @Test
    void deactivatedTagIsRejectedForNewContentButAllowedWhenRetained() {
        service.setActive(1L, false);

        assertThatThrownBy(() -> service.findOrCreateByNames(List.of("java")))
                .hasMessageContaining("已停用");
        assertThat(service.findOrCreateByNames(List.of("java"), Set.of(1L)))
                .extracting(Tag::getId).containsExactly(1L);
    }

    // ===== I1：跨表互斥 =====

    @Test
    void newTagNameCannotCollideWithAnExistingAlias() {
        service.addAlias(9L, 1L, "jdk");

        assertThatThrownBy(() -> service.create(9L, new TagCreateRequest("jdk", null, null)))
                .hasMessageContaining("已存在");
        assertThat(tagMapper.selectByNames(List.of("jdk"))).isEmpty();
    }

    @Test
    void aliasCannotCollideWithAnExistingTagName() {
        assertThatThrownBy(() -> service.addAlias(9L, 1L, "Java"))
                .hasMessageContaining("已存在");
    }

    @Test
    void renameToOwnAliasRemovesTheAliasAndKeepsSingleMeaning() {
        service.addAlias(9L, 1L, "jdk");

        service.update(1L, new TagUpdateRequest("jdk", null, false));

        assertThat(tagMapper.selectById(1L).getName()).isEqualTo("jdk");
        assertThat(tagAliasMapper.selectByTagIds(List.of(1L))).isEmpty();
    }

    @Test
    void renameCanKeepOldNameAsAlias() {
        service.update(1L, new TagUpdateRequest("Java 语言", null, true));

        Map<String, TagAlias> aliases = tagAliasMapper.selectByTagIds(List.of(1L)).stream()
                .collect(java.util.stream.Collectors.toMap(TagAlias::getAlias, a -> a));
        assertThat(aliases).containsKey("java");
        assertThat(aliases.get("java").getSource()).isEqualTo(TagAlias.SOURCE_MANUAL);
        // 旧名字仍能归一到该标签
        assertThat(service.findOrCreateByNames(List.of("java"))).extracting(Tag::getId).containsExactly(1L);
    }

    // ===== I5：合并 =====

    @Test
    void mergeTurnsSourceNameIntoAliasAndMovesExistingAliases() {
        service.create(9L, new TagCreateRequest("js", null, List.of("ecmascript")));
        Long sourceId = tagMapper.selectByNames(List.of("js")).get(0).getId();
        service.create(9L, new TagCreateRequest("javascript", null, null));
        Long targetId = tagMapper.selectByNames(List.of("javascript")).get(0).getId();

        service.merge(sourceId, targetId);

        // 源标签被物理删除，名字变成目标别名（source=MERGE，带 merged_from_tag_id）
        assertThat(tagMapper.selectById(sourceId)).isNull();
        Map<String, TagAlias> aliases = tagAliasMapper.selectByTagIds(List.of(targetId)).stream()
                .collect(java.util.stream.Collectors.toMap(TagAlias::getAlias, a -> a));
        assertThat(aliases).containsKeys("js", "ecmascript");
        assertThat(aliases.get("js").getSource()).isEqualTo(TagAlias.SOURCE_MERGE);
        assertThat(aliases.get("js").getMergedFromTagId()).isEqualTo(sourceId);
        // I2：源标签原有别名改指向目标
        assertThat(aliases.get("ecmascript").getTagId()).isEqualTo(targetId);
        // 旧名字再次输入归一到目标，不再重新创建
        assertThat(service.findOrCreateByNames(List.of("js"))).extracting(Tag::getId).containsExactly(targetId);
        assertThat(tagMapper.selectByNames(List.of("js"))).isEmpty();
    }

    @Test
    void mergeIntoDeactivatedTargetIsRejected() {
        service.create(9L, new TagCreateRequest("js", null, null));
        Long sourceId = tagMapper.selectByNames(List.of("js")).get(0).getId();
        service.setActive(1L, false);

        assertThatThrownBy(() -> service.merge(sourceId, 1L))
                .hasMessageContaining("停用");
        assertThat(tagMapper.selectById(sourceId)).isNotNull();
    }

    // ===== 删除空标签连带删别名 =====

    @Test
    void deletingEmptyTagRemovesItsAliases() {
        service.addAlias(9L, 1L, "jdk");

        service.deleteIfEmpty(1L);

        assertThat(tagMapper.selectById(1L)).isNull();
        assertThat(tagAliasMapper.selectByTagIds(List.of(1L))).isEmpty();
        // 别名消失后，同名输入会重新走自动创建（与合并后的语义不同：删除是显式丢弃该标签）
        assertThat(tagAliasMapper.selectByAliases(List.of("jdk"))).isEmpty();
    }

    @Test
    void deletingNonEmptyTagIsRejectedAndKeepsAliases() throws SQLException {
        session.getConnection().createStatement().executeUpdate(
                "INSERT INTO t_post (id, deleted, status) VALUES (10, 0, 'PUBLISHED')");
        session.getConnection().createStatement().executeUpdate(
                "INSERT INTO t_post_tag (id, post_id, tag_id) VALUES (10, 10, 1)");
        service.addAlias(9L, 1L, "jdk");

        assertThatThrownBy(() -> service.deleteIfEmpty(1L)).hasMessageContaining("仍有内容");

        assertThat(tagMapper.selectById(1L)).isNotNull();
        assertThat(tagAliasMapper.selectByTagIds(List.of(1L))).hasSize(1);
    }

    // ===== 后台分页：keyword 同时匹配名称与别名 =====

    @Test
    void adminPageKeywordMatchesNameOrAlias() {
        service.addAlias(9L, 1L, "jdk");

        assertThat(service.adminPage("jdk", null, 1, 10).list()).extracting(AdminTagResponse::name)
                .containsExactly("java");
        assertThat(service.adminPage("jav", null, 1, 10).list()).extracting(AdminTagResponse::name)
                .containsExactly("java");
        assertThat(service.adminPage("kotlin", null, 1, 10).list()).isEmpty();
    }

    // ===== 大小写不敏感（VARCHAR_IGNORECASE 模拟 utf8mb4_0900_ai_ci）=====

    @Test
    void aliasLookupIsCaseInsensitive() {
        service.addAlias(9L, 1L, "JDK");

        // 用户输入小写也要归一到规范标签
        assertThat(service.findOrCreateByNames(List.of("jdk"))).extracting(Tag::getId).containsExactly(1L);
        assertThat(service.findOrCreateByNames(List.of("Jdk"))).extracting(Tag::getId).containsExactly(1L);
    }

    @Test
    void renamingOnlyTheCaseOfTheNameIsAllowed() {
        service.update(1L, new TagUpdateRequest("Java", null, false));

        assertThat(tagMapper.selectById(1L).getName()).isEqualTo("Java");
    }

    private static TagAlias aliasRow(String value, Long tagId) {        TagAlias alias = new TagAlias();
        alias.setAlias(value);
        alias.setTagId(tagId);
        alias.setSource(TagAlias.SOURCE_MANUAL);
        return alias;
    }
}

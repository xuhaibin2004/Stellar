package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.identity.dto.AdminBadgeSaveRequest;
import com.stellarloft.identity.dto.AdminBadgeUpdateRequest;
import com.stellarloft.identity.entity.Badge;
import com.stellarloft.identity.map.BadgeMapper;
import com.stellarloft.identity.map.UserBadgeMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.vo.BadgeAdminItem;
import com.stellarloft.identity.vo.BadgeView;
import com.stellarloft.moderation.api.AuditRecorder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.mybatis.spring.MyBatisExceptionTranslator;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 徽章后台 CRUD 与人工颁撤的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL} + 真实 MyBatis-Plus）。
 *
 * <p>重点验证 Mockito 覆盖不了的语义：uk_code 在逻辑删下仍全局占坑（重复建章 / 删除后重建
 * 都要落到 409/20007）、@TableLogic 过滤已删行、系统徽章的不可删 / 不可停用、
 * 手颁幂等（uk_user_badge 兜底 + 事件只发一次）、停用徽章禁止新授予与 holderCount 的
 * GROUP BY 组装。
 *
 * <p>建表 = V7__init_reputation_badge.sql 的 t_badge / t_user_badge（去 ENGINE / CHARSET 子句），
 * 随后<b>逐字执行 V48__admin_badge_and_reputation_ops.sql 中 t_badge 的语句</b>：兼做迁移 DDL
 * 在 H2 MODE=MySQL 下的语法回归。迁移 SQL 改动时必须同步更新 {@link #V48_BADGE_STATEMENTS}。
 */
class BadgeAdminSqlTest {

    private static final long OPERATOR_ID = 9L;
    private static final long USER_ID = 42L;

    /** V48 中 t_badge 语句的逐字副本（去掉注释与分号） */
    private static final String[] V48_BADGE_STATEMENTS = {
            "ALTER TABLE t_badge ADD COLUMN is_system TINYINT NOT NULL DEFAULT 0 "
                    + "COMMENT '系统内置规则徽章（不可删/不可改 code/不可停用）：1 是 / 0 否' AFTER sort_order",
            "ALTER TABLE t_badge ADD COLUMN is_active TINYINT NOT NULL DEFAULT 1 "
                    + "COMMENT '是否启用：1 启用 / 0 停用（停用后不可新授予）' AFTER is_system",
            "ALTER TABLE t_badge ADD COLUMN created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP "
                    + "COMMENT '创建时间' AFTER is_active",
            "ALTER TABLE t_badge ADD COLUMN updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP "
                    + "ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间' AFTER created_at",
            "ALTER TABLE t_badge ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 "
                    + "COMMENT '逻辑删除：0 否 / 1 是（uk_code 全局唯一，code 一经创建永久占坑）' AFTER updated_at",
            "UPDATE t_badge SET is_system = 1 WHERE id IN (1, 2, 3, 4, 5, 6, 7, 8) "
                    + "OR code IN ('FIRST_POST', 'FIRST_QUESTION', 'FIRST_ANSWER', 'FIRST_ACCEPTED', "
                    + "'POSTS_10', 'ANSWERS_10', 'FOLLOWERS_10', 'REPUTATION_500')",
            "ALTER TABLE t_badge ADD INDEX idx_badge_active_sort (deleted, is_active, sort_order, id)"};

    private JdbcTemplate jdbc;
    private TransactionTemplate transactionTemplate;
    private BadgeMapper badgeMapper;
    private UserBadgeMapper userBadgeMapper;
    private UserMapper userMapper;
    private ApplicationEventPublisher eventPublisher;
    private BadgeServiceImpl service;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:badge_admin_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        createSchema();

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment(
                "h2", new SpringManagedTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        // 手工装配（非 Spring 容器）必须显式补上雪花 ID 生成器（自定义徽章的 @TableId 插入要用）
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        configuration.addMapper(BadgeMapper.class);
        configuration.addMapper(UserBadgeMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        // SqlSessionTemplate：异常翻译把 H2 唯一键冲突转成 Spring DuplicateKeyException（grantInTransaction 依赖）
        SqlSessionTemplate session = new SqlSessionTemplate(factory, ExecutorType.SIMPLE,
                new MyBatisExceptionTranslator(dataSource, true));
        badgeMapper = session.getMapper(BadgeMapper.class);
        userBadgeMapper = session.getMapper(UserBadgeMapper.class);
        userMapper = mock(UserMapper.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        service = new BadgeServiceImpl(badgeMapper, userBadgeMapper, userMapper,
                mock(BlockService.class), eventPublisher, transactionTemplate, mock(AuditRecorder.class));
    }

    private void createSchema() {
        // V7__init_reputation_badge.sql 的 t_badge / t_user_badge（列定义逐字，去掉表尾 ENGINE / CHARSET）
        jdbc.execute("CREATE TABLE t_badge ("
                + "id BIGINT NOT NULL COMMENT '固定小 ID（1-8），便于前端与种子维护',"
                + "code VARCHAR(32) NOT NULL COMMENT '程序判定用唯一编码',"
                + "name VARCHAR(32) NOT NULL COMMENT '展示名',"
                + "description VARCHAR(200) NOT NULL COMMENT '获得条件说明',"
                + "icon VARCHAR(16) NOT NULL COMMENT '图标字符（emoji）',"
                + "sort_order INT NOT NULL DEFAULT 0 COMMENT '升序展示',"
                + "PRIMARY KEY (id),"
                + "UNIQUE KEY uk_code (code))");
        jdbc.execute("CREATE TABLE t_user_badge ("
                + "id BIGINT NOT NULL COMMENT '雪花 ID',"
                + "user_id BIGINT NOT NULL COMMENT '用户 ID',"
                + "badge_id BIGINT NOT NULL COMMENT '徽章 ID（t_badge.id）',"
                + "awarded_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '授予时间',"
                + "PRIMARY KEY (id),"
                + "UNIQUE KEY uk_user_badge (user_id, badge_id),"
                + "KEY idx_badge (badge_id))");
        for (String sql : V48_BADGE_STATEMENTS) {
            jdbc.execute(sql);
        }
    }

    @AfterEach
    void tearDown() {
        // 无需清理：每个用例使用独立 UUID 命名的内存库
    }

    // ===== CRUD =====

    @Test
    void createBadgeWritesCustomDefinitionWithDefaults() {
        BadgeAdminItem created = service.createBadge(OPERATOR_ID,
                new AdminBadgeSaveRequest("STARGAZER", "观星者", "收藏 100 篇帖子", "🔭", 90, null));

        assertThat(created.id()).isNotNull();
        assertThat(created.isSystem()).isFalse();
        assertThat(created.isActive()).isTrue();
        assertThat(created.holderCount()).isZero();
        // DB 实测：is_system 恒 0、is_active 默认 1
        Boolean system = jdbc.queryForObject(
                "SELECT is_system = 0 AND is_active = 1 FROM t_badge WHERE code = 'STARGAZER'", Boolean.class);
        assertThat(system).isTrue();
    }

    @Test
    void duplicateCodeIsRejectedAsConflict() {
        service.createBadge(OPERATOR_ID,
                new AdminBadgeSaveRequest("STARGAZER", "观星者", "说明", "🔭", null, null));

        assertThatThrownBy(() -> service.createBadge(OPERATOR_ID,
                new AdminBadgeSaveRequest("STARGAZER", "又建一次", "说明", "🔭", null, null)))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("徽章编码已存在")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
    }

    @Test
    void logicallyDeletedBadgeKeepsOccupyingItsCode() {
        BadgeAdminItem created = service.createBadge(OPERATOR_ID,
                new AdminBadgeSaveRequest("EPHEMERAL", "临时章", "说明", "🌱", null, null));
        service.deleteBadge(OPERATOR_ID, created.id());
        // @TableLogic：删除后定义不可再读
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_badge WHERE code = 'EPHEMERAL' AND deleted = 0", Long.class)).isZero();

        // uk_code 全局唯一（逻辑删不清坑）：code 一经创建永久占坑
        assertThatThrownBy(() -> service.createBadge(OPERATOR_ID,
                new AdminBadgeSaveRequest("EPHEMERAL", "复活章", "说明", "🌱", null, null)))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.DUPLICATE_RESOURCE));
    }

    @Test
    void systemBadgeCannotBeDisabledUpdatedCodeOrDeleted() {
        seedBadge(1L, "FIRST_POST", 1, 1, 0);

        // 停用系统徽章 → 409（自动发奖规则硬编码依赖其 code）
        assertThatThrownBy(() -> service.updateBadge(OPERATOR_ID, 1L,
                new AdminBadgeUpdateRequest("初来乍到", "发布第一篇帖子", "🌱", 10, false)))
                .isInstanceOf(BizException.class)
                .hasMessage("系统内置徽章不可停用（自动发奖规则会失效）");

        // 删除系统徽章 → 409
        assertThatThrownBy(() -> service.deleteBadge(OPERATOR_ID, 1L))
                .isInstanceOf(BizException.class)
                .hasMessage("系统内置徽章禁止删除");

        // 改名 / 图标 / 排序合法，code 不在更新集（DB 里 code 原样）
        BadgeAdminItem updated = service.updateBadge(OPERATOR_ID, 1L,
                new AdminBadgeUpdateRequest("初来乍到（更名）", "发布第一篇帖子", "🌱", 11, true));
        assertThat(updated.code()).isEqualTo("FIRST_POST");
        String code = jdbc.queryForObject("SELECT code FROM t_badge WHERE id = 1", String.class);
        assertThat(code).isEqualTo("FIRST_POST");
        Integer sortOrder = jdbc.queryForObject("SELECT sort_order FROM t_badge WHERE id = 1", Integer.class);
        assertThat(sortOrder).isEqualTo(11);
    }

    @Test
    void deleteRequiresZeroHolders() {
        BadgeAdminItem created = service.createBadge(OPERATOR_ID,
                new AdminBadgeSaveRequest("EVENT_ONLY", "活动章", "说明", "🎯", null, null));
        when(userMapper.selectById(USER_ID)).thenReturn(userWithId());
        service.grantManual(OPERATOR_ID, USER_ID, "EVENT_ONLY", "活动补发");

        assertThatThrownBy(() -> service.deleteBadge(OPERATOR_ID, created.id()))
                .isInstanceOf(BizException.class)
                .hasMessage("已有用户获得该徽章，请改为停用");

        service.revokeManual(OPERATOR_ID, USER_ID, "EVENT_ONLY", "活动撤销");
        service.deleteBadge(OPERATOR_ID, created.id());
        assertThat(badgeMapper.selectById(created.id())).isNull();
    }

    // ===== 手颁 / 回收 =====

    @Test
    void grantRejectsUnknownUserUnknownCodeAndInactiveBadge() {
        when(userMapper.selectById(USER_ID)).thenReturn(null);
        assertThatThrownBy(() -> service.grantManual(OPERATOR_ID, USER_ID, "FIRST_POST", null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        when(userMapper.selectById(USER_ID)).thenReturn(userWithId());
        assertThatThrownBy(() -> service.grantManual(OPERATOR_ID, USER_ID, "NOT_THERE", null))
                .isInstanceOf(BizException.class)
                .hasMessage("徽章不存在");

        seedBadge(30L, "RETIRED_EVENT", 0, 0, 0);
        assertThatThrownBy(() -> service.grantManual(OPERATOR_ID, USER_ID, "RETIRED_EVENT", null))
                .isInstanceOf(BizException.class)
                .hasMessage("徽章已停用，不可新授予");
    }

    @Test
    void duplicateGrantIsIdempotentAndPublishesEventOnce() {
        when(userMapper.selectById(USER_ID)).thenReturn(userWithId());
        seedBadge(1L, "FIRST_POST", 1, 1, 0);

        assertThat(service.grantManual(OPERATOR_ID, USER_ID, "FIRST_POST", "运营补偿")).isTrue();
        assertThat(service.grantManual(OPERATOR_ID, USER_ID, "FIRST_POST", "重复补发")).isFalse();

        // uk_user_badge 兜底：只有一行；BadgeAwardedEvent 只发一次
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_user_badge WHERE user_id = ? AND badge_id = 1", Long.class, USER_ID))
                .isEqualTo(1L);
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(1)).publishEvent(events.capture());
        assertThat(events.getValue())
                .isInstanceOf(com.stellarloft.identity.event.BadgeAwardedEvent.class);
    }

    @Test
    void revokeRemovesHeldRowOnly() {
        when(userMapper.selectById(USER_ID)).thenReturn(userWithId());
        seedBadge(1L, "FIRST_POST", 1, 1, 0);
        seedBadge(2L, "FIRST_ANSWER", 1, 1, 0);
        service.grantManual(OPERATOR_ID, USER_ID, "FIRST_POST", null);
        service.grantManual(OPERATOR_ID, USER_ID, "FIRST_ANSWER", null);

        // 未持有的徽章撤销 → 404
        assertThatThrownBy(() -> service.revokeManual(OPERATOR_ID, USER_ID, "NOT_THERE", null))
                .isInstanceOf(BizException.class)
                .hasMessage("徽章不存在");

        service.revokeManual(OPERATOR_ID, USER_ID, "FIRST_POST", "误颁回收");

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_user_badge WHERE user_id = ? AND badge_id = 1", Long.class, USER_ID))
                .isZero();
        // 另一枚不受影响
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_user_badge WHERE user_id = ? AND badge_id = 2", Long.class, USER_ID))
                .isEqualTo(1L);
    }

    // ===== 列表语义 =====

    @Test
    void listAllForAdminAssemblesHolderCountsInOneGroupBy() {
        seedBadge(1L, "FIRST_POST", 1, 1, 0);
        seedBadge(2L, "FIRST_ANSWER", 1, 1, 0);
        seedBadge(3L, "CUSTOM", 0, 1, 0);
        jdbc.update("INSERT INTO t_user_badge (id, user_id, badge_id) VALUES (?, ?, 1)", 100L, USER_ID);
        jdbc.update("INSERT INTO t_user_badge (id, user_id, badge_id) VALUES (?, ?, 1)", 101L, 43L);

        List<BadgeAdminItem> items = service.listAllForAdmin();

        assertThat(items).extracting(BadgeAdminItem::code)
                .containsExactly("FIRST_POST", "FIRST_ANSWER", "CUSTOM");
        assertThat(items).extracting(BadgeAdminItem::holderCount).containsExactly(2, 0, 0);
        assertThat(items).extracting(BadgeAdminItem::isSystem).containsExactly(true, true, false);
    }

    @Test
    void guestCatalogFiltersInactiveWhileOwnerKeepsHistoricalBadges() {
        seedBadge(1L, "FIRST_POST", 1, 1, 0);
        seedBadge(2L, "RETIRED_EVENT", 0, 0, 0);
        when(userMapper.selectById(USER_ID)).thenReturn(userWithId());
        jdbc.update("INSERT INTO t_user_badge (id, user_id, badge_id) VALUES (?, ?, 2)", 102L, USER_ID);

        // 游客图鉴：停用徽章不再出现
        List<BadgeView> definitions = service.listDefinitions();
        assertThat(definitions).extracting(BadgeView::code).containsExactly("FIRST_POST");

        // 徽章墙并集：停用的旧活动徽章对已持有者仍作纪念展示（earned=true）
        List<BadgeView> wall = service.listWithOwnership(USER_ID);
        assertThat(wall).extracting(BadgeView::code).containsExactly("FIRST_POST", "RETIRED_EVENT");
        assertThat(wall.get(0).earned()).isFalse();
        assertThat(wall.get(1).earned()).isTrue();
    }

    @Test
    void grantAuditCarriesOperatorAndReason() {
        when(userMapper.selectById(USER_ID)).thenReturn(userWithId());
        seedBadge(1L, "FIRST_POST", 1, 1, 0);
        AuditRecorder auditRecorder = mock(AuditRecorder.class);
        service = new BadgeServiceImpl(badgeMapper, userBadgeMapper, userMapper,
                mock(BlockService.class), eventPublisher, transactionTemplate, auditRecorder);

        service.grantManual(OPERATOR_ID, USER_ID, "FIRST_POST", "运营补偿");

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(auditRecorder).record(org.mockito.ArgumentMatchers.eq(OPERATOR_ID),
                org.mockito.ArgumentMatchers.eq("BADGE_GRANT"),
                org.mockito.ArgumentMatchers.eq("USER"),
                org.mockito.ArgumentMatchers.eq(USER_ID), detail.capture());
        assertThat(detail.getValue()).contains("code=FIRST_POST").contains("运营补偿");
    }

    // ===== helpers =====

    private void seedBadge(long id, String code, int isSystem, int isActive, int deleted) {
        jdbc.update("INSERT INTO t_badge (id, code, name, description, icon, sort_order, "
                        + "is_system, is_active, deleted) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, code, "徽章" + id, "说明" + id, "🏆", (int) id * 10, isSystem, isActive, deleted);
    }

    private static com.stellarloft.identity.entity.User userWithId() {
        com.stellarloft.identity.entity.User user = new com.stellarloft.identity.entity.User();
        user.setId(USER_ID);
        user.setUsername("user" + USER_ID);
        return user;
    }
}

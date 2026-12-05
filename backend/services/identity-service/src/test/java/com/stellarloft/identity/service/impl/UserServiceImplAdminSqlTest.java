package com.stellarloft.identity.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.cache.UserSnapshotCache;
import com.stellarloft.identity.api.AdminReputationAdjustResponse;
import com.stellarloft.identity.api.AdminUserItem;
import com.stellarloft.identity.api.ReputationLevel;
import com.stellarloft.identity.domain.service.SensitiveContentGuard;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.ReputationLogMapper;
import com.stellarloft.identity.map.UserFollowMapper;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserTechTagMapper;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.service.BlockService;
import com.stellarloft.identity.service.UserPunishmentExpiryService;
import com.stellarloft.identity.service.UserTokenService;
import com.stellarloft.identity.vo.UserStatus;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.MyBatisExceptionTranslator;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 角色升降 / DISABLED 启停 / 人工调分的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL}
 * + 真实 MyBatis-Plus Mapper，装配方式与 {@code BlockServiceImplConcurrencyTest} 同源）。
 *
 * <p>重点验证 Mockito 覆盖不了的语义：{@code selectActiveAdminIdsForUpdate} 只数
 * 「ACTIVE 且未删」的 ADMIN；disable 的列级清空（banned_until / muted_until / punish_reason）；
 * adminPage 的 DISABLED 精准过滤；调分在真实账本上的 {@code SUM(delta) == t_user.reputation}
 * 不变量与 applied==0 不写行。
 *
 * <p>建表 = V1 的 t_user（列定义逐字）与 V7 的 t_reputation_log，随后<b>逐字执行
 * V48__admin_badge_and_reputation_ops.sql 中 t_reputation_log 的语句</b>：兼做迁移 DDL
 * 在 H2 MODE=MySQL 下的语法回归。迁移 SQL 改动时必须同步更新 {@link #V48_REPUTATION_STATEMENTS}。
 */
class UserServiceImplAdminSqlTest {

    private static final long OPERATOR_ID = 9L;
    private static final long TARGET_ID = 2L;

    /** V48 中 t_reputation_log 语句的逐字副本（去掉注释与分号） */
    private static final String[] V48_REPUTATION_STATEMENTS = {
            "ALTER TABLE t_reputation_log ADD COLUMN operator_id BIGINT NULL "
                    + "COMMENT '操作人用户 ID；自动声望事件为 NULL，仅 ADMIN_ADJUST 写入' AFTER target_id",
            "ALTER TABLE t_reputation_log ADD COLUMN reason VARCHAR(255) NULL "
                    + "COMMENT '管理员人工调分原因；自动声望事件为 NULL' AFTER operator_id",
            "ALTER TABLE t_reputation_log MODIFY COLUMN action VARCHAR(32) NOT NULL "
                    + "COMMENT '见 ReputationAction 枚举（含 ADMIN_ADJUST）'"};

    private JdbcTemplate jdbc;
    private UserMapper userMapper;
    private ReputationLogMapper reputationLogMapper;
    private ApplicationEventPublisher eventPublisher;
    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:user_admin_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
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
        configuration.addMapper(UserMapper.class);
        configuration.addMapper(ReputationLogMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        SqlSessionTemplate session = new SqlSessionTemplate(factory, ExecutorType.SIMPLE,
                new MyBatisExceptionTranslator(dataSource, true));
        userMapper = session.getMapper(UserMapper.class);
        reputationLogMapper = session.getMapper(ReputationLogMapper.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        service = new UserServiceImpl(userMapper, mock(UserTechTagMapper.class),
                mock(UserFollowMapper.class), reputationLogMapper, mock(BadgeService.class),
                eventPublisher, mock(BlockService.class), mock(UserTokenService.class),
                mock(UserSnapshotCache.class), mock(UserPunishmentExpiryService.class),
                mock(SensitiveContentGuard.class));
    }

    /** V1 的 t_user 列定义（与 BlockServiceImplConcurrencyTest 同一最小集，够查够改即可） */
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
        // V7 的 t_reputation_log（列定义逐字）
        jdbc.execute("CREATE TABLE t_reputation_log ("
                + "id BIGINT NOT NULL COMMENT '雪花 ID',"
                + "user_id BIGINT NOT NULL COMMENT '声望归属用户 ID',"
                + "action VARCHAR(32) NOT NULL COMMENT '见 ReputationAction 枚举',"
                + "delta INT NOT NULL COMMENT '实际变更值（受 0 下限截断后；为 0 时不写行）',"
                + "target_type VARCHAR(16) NULL COMMENT 'POST / QUESTION / ANSWER；无目标时为 NULL',"
                + "target_id BIGINT NULL COMMENT '目标内容 ID（前端据此跳转）',"
                + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',"
                + "PRIMARY KEY (id),"
                + "KEY idx_user_created (user_id, created_at))");
        for (String sql : V48_REPUTATION_STATEMENTS) {
            jdbc.execute(sql);
        }
    }

    // ===== 角色升降 =====

    @Test
    void activeAdminCountReadCountsOnlyActiveNonDeletedAdmins() {
        insertUser(OPERATOR_ID, "ADMIN", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertUser(TARGET_ID, "ADMIN", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertUser(3L, "ADMIN", UserStatus.DISABLED, null, null, null, 0, 0);
        insertUser(4L, "ADMIN", UserStatus.BANNED, null, null, null, 0, 0);
        insertUser(5L, "ADMIN", UserStatus.ACTIVE, null, null, null, 0, 1);

        // SQL 语义：停用 / 封禁 / 已删的 ADMIN 都不计入末位守卫
        List<Long> ids = userMapper.selectActiveAdminIdsForUpdate();
        assertThat(ids).containsExactlyInAnyOrder(OPERATOR_ID, TARGET_ID);

        // 两名活跃 ADMIN 时降级成功，DB 中角色真实变更
        service.updateRole(OPERATOR_ID, TARGET_ID, "USER");
        String role = jdbc.queryForObject("SELECT role FROM t_user WHERE id = ?", String.class, TARGET_ID);
        assertThat(role).isEqualTo("USER");
    }

    // ===== DISABLED 停用 / 启用 =====

    @Test
    void disableFromBannedClearsBothExpiryColumnsInRealSql() {
        insertUser(OPERATOR_ID, "ADMIN", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertUser(TARGET_ID, "USER", UserStatus.BANNED,
                LocalDateTime.now().plusDays(3), LocalDateTime.now().plusDays(1), "恶意刷帖", 0, 0);

        service.disableUser(OPERATOR_ID, TARGET_ID, "长期灌水");

        // 10.2 验收：disable 后 banned_until / muted_until 双清，且 punish_reason 落停用理由
        String status = jdbc.queryForObject("SELECT status FROM t_user WHERE id = ?", String.class, TARGET_ID);
        assertThat(status).isEqualTo(UserStatus.DISABLED);
        Long cleared = jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_user WHERE id = ? AND banned_until IS NULL AND muted_until IS NULL",
                Long.class, TARGET_ID);
        assertThat(cleared).isEqualTo(1L);
        String reason = jdbc.queryForObject("SELECT punish_reason FROM t_user WHERE id = ?",
                String.class, TARGET_ID);
        assertThat(reason).isEqualTo("长期灌水");
    }

    @Test
    void enableFromDisabledRestoresActiveAndClearsAllPunishFields() {
        insertUser(OPERATOR_ID, "ADMIN", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertUser(TARGET_ID, "USER", UserStatus.DISABLED,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().minusDays(1), "历史停用", 0, 0);
        // 该账号曾进入过注销冻结（V54）：重新启用必须放弃冻结标记
        jdbc.update("UPDATE t_user SET deletion_frozen_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(5)), TARGET_ID);

        service.enableUser(OPERATOR_ID, TARGET_ID);

        String status = jdbc.queryForObject("SELECT status FROM t_user WHERE id = ?", String.class, TARGET_ID);
        assertThat(status).isEqualTo(UserStatus.ACTIVE);
        Long cleaned = jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_user WHERE id = ? AND banned_until IS NULL "
                        + "AND muted_until IS NULL AND punish_reason IS NULL "
                        + "AND deletion_frozen_at IS NULL",
                Long.class, TARGET_ID);
        assertThat(cleaned).isEqualTo(1L);
    }

    /**
     * 管理员停用必须清掉残留的注销冻结标记：否则「冻结过 → 管理员启用 → 再次停用」的账号
     * 会带着旧标记被注销流程误判为「已在冻结中」，从而跳过 ACTIVE 校验。
     */
    @Test
    void disableClearsStaleDeletionFreezeMarker() {
        insertUser(OPERATOR_ID, "ADMIN", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertUser(TARGET_ID, "USER", UserStatus.DISABLED, null, null, null, 0, 0);
        jdbc.update("UPDATE t_user SET deletion_frozen_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(5)), TARGET_ID);

        service.disableUser(OPERATOR_ID, TARGET_ID, "再次停用");

        Integer frozen = jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_user WHERE id = ? AND deletion_frozen_at IS NOT NULL",
                Integer.class, TARGET_ID);
        assertThat(frozen).isZero();
    }

    // ===== 后台列表 =====

    @Test
    void adminPageFiltersDisabledPrecisely() {
        insertUser(10L, "USER", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertUser(11L, "USER", UserStatus.BANNED, null, null, null, 0, 0);
        insertUser(12L, "USER", UserStatus.DISABLED, null, null, null, 0, 0);
        insertUser(13L, "USER", UserStatus.DISABLED, null, null, null, 0, 1);

        // 10.2 验收：GET /api/admin/users?status=DISABLED 准确分页（逻辑删行不可见）
        PageResult<AdminUserItem> disabled = service.adminPage(null, "DISABLED", 1, 10);
        assertThat(disabled.total()).isEqualTo(1);
        assertThat(disabled.list()).singleElement()
                .satisfies(item -> assertThat(item.id()).isEqualTo(12L));

        PageResult<AdminUserItem> all = service.adminPage(null, "ALL", 1, 10);
        assertThat(all.total()).isEqualTo(3);
    }

    // ===== 人工调分 =====

    @Test
    void negativeAdjustmentKeepsLedgerSumEqualToReputation() {
        insertUser(OPERATOR_ID, "ADMIN", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertUser(TARGET_ID, "USER", UserStatus.ACTIVE, null, null, null, 10, 0);
        insertLedger(100L, TARGET_ID, "POST_LIKED", 5);
        insertLedger(101L, TARGET_ID, "POST_FAVORITED", 5);

        AdminReputationAdjustResponse response =
                service.adjustReputationByAdmin(OPERATOR_ID, TARGET_ID, -50, "刷分处罚");

        assertThat(response.previousReputation()).isEqualTo(10);
        assertThat(response.appliedDelta()).isEqualTo(-10);
        assertThat(response.currentReputation()).isZero();
        assertThat(response.currentLevel()).isEqualTo(ReputationLevel.of(0));

        Integer reputation = jdbc.queryForObject("SELECT reputation FROM t_user WHERE id = ?",
                Integer.class, TARGET_ID);
        assertThat(reputation).isZero();
        Long sum = jdbc.queryForObject("SELECT SUM(delta) FROM t_reputation_log WHERE user_id = ?",
                Long.class, TARGET_ID);
        // 10.2 验收：SUM(delta) == t_user.reputation == 0
        assertThat(sum).isZero();
        Integer newRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_reputation_log WHERE action = 'ADMIN_ADJUST' "
                        + "AND operator_id = ? AND reason = '刷分处罚' AND delta = -10 AND target_id = ?",
                Integer.class, OPERATOR_ID, TARGET_ID);
        assertThat(newRows).isEqualTo(1);
    }

    @Test
    void adjustmentBeyondZeroFloorAddsNoLedgerRow() {
        insertUser(OPERATOR_ID, "ADMIN", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertUser(TARGET_ID, "USER", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertLedger(100L, TARGET_ID, "POST_LIKED", 2);
        insertLedger(101L, TARGET_ID, "POST_LIKE_CANCELED", -2);

        AdminReputationAdjustResponse response =
                service.adjustReputationByAdmin(OPERATOR_ID, TARGET_ID, -20, "再扣");

        assertThat(response.appliedDelta()).isZero();
        assertThat(response.currentReputation()).isZero();
        // 10.2 验收：applied=0 不新增 t_reputation_log 行
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM t_reputation_log WHERE user_id = ?",
                Integer.class, TARGET_ID);
        assertThat(rows).isEqualTo(2);
    }

    @Test
    void positiveAdjustmentWritesTrailAndTriggersBadgeEvaluation() {
        insertUser(OPERATOR_ID, "ADMIN", UserStatus.ACTIVE, null, null, null, 0, 0);
        insertUser(TARGET_ID, "USER", UserStatus.ACTIVE, null, null, null, 400, 0);

        AdminReputationAdjustResponse response =
                service.adjustReputationByAdmin(OPERATOR_ID, TARGET_ID, 600, "活动奖励");

        assertThat(response.currentReputation()).isEqualTo(1000);
        Integer reputation = jdbc.queryForObject("SELECT reputation FROM t_user WHERE id = ?",
                Integer.class, TARGET_ID);
        assertThat(reputation).isEqualTo(1000);
        // 10.2 验收：+600 自动评估徽章（REPUTATION_500 门槛）
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(events.capture());
        assertThat(events.getValue()).isInstanceOf(com.stellarloft.identity.listener.BadgeEvaluationEvent.class);
    }

    // ===== helpers =====

    private void insertUser(long id, String role, String status, LocalDateTime bannedUntil,
                            LocalDateTime mutedUntil, String punishReason, int reputation, int deleted) {
        jdbc.update("INSERT INTO t_user (id, username, nickname, role, status, banned_until, muted_until, "
                        + "punish_reason, reputation, deleted) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, "user" + id, "昵称" + id, role, status, bannedUntil, mutedUntil,
                punishReason, reputation, deleted);
    }

    private void insertLedger(long id, long userId, String action, int delta) {
        jdbc.update("INSERT INTO t_reputation_log (id, user_id, action, delta) VALUES (?, ?, ?, ?)",
                id, userId, action, delta);
    }
}

package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.dto.AdminLogQuery;
import com.stellarloft.governance.entity.ModerationLog;
import com.stellarloft.governance.map.ModerationLogMapper;
import com.stellarloft.governance.vo.AdminLogItem;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.SystemOperator;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 后台日志多维过滤与导出游标的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL} + 真实
 * MyBatis-Plus，与生产同口径）。
 *
 * <p>重点验证 Mockito 覆盖不了的语义：targetType+targetId 组合精准命中（含 ANNOUNCEMENT /
 * BOARD / TAG / LOG 等非举报目标）、status=ALL 放行 FAILED/UNKNOWN、from..to 时间窗、
 * 导出游标 {@code id < lastId + ORDER BY id DESC + LIMIT} 的倒序翻批与缺省 30 天窗口。
 *
 * <p>建表 = V5 列 + V34 的 status/error，随后<b>逐字执行 V47__login_audit_and_moderation_log_indexes.sql
 * 中 t_moderation_log 的语句</b>：兼做迁移 DDL 在 H2 MODE=MySQL 下的语法回归。
 * 迁移 SQL 改动时必须同步更新 {@link #V47_STATEMENTS}。
 */
class ModerationLogServiceImplSqlTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 12, 0);

    /** V47 中 t_moderation_log 语句的逐字副本（去掉注释与分号） */
    private static final String[] V47_STATEMENTS = {
            "ALTER TABLE t_moderation_log ADD INDEX idx_mod_log_target_created_id (target_type, target_id, created_at, id)",
            "ALTER TABLE t_moderation_log ADD INDEX idx_mod_log_created_id (created_at, id)"};

    private DataSource dataSource;
    private SqlSession session;
    private ModerationLogServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:mod_log_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            // 按 V5__init_moderation.sql 建 t_moderation_log，叠加 V34 的 status / error 列
            st.execute("CREATE TABLE t_moderation_log ("
                    + "id BIGINT NOT NULL,"
                    + "operator_id BIGINT NOT NULL,"
                    + "action VARCHAR(32) NOT NULL,"
                    + "target_type VARCHAR(16) NOT NULL,"
                    + "target_id BIGINT NOT NULL,"
                    + "detail VARCHAR(500) NULL,"
                    + "status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS',"
                    + "error VARCHAR(255) NULL,"
                    + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                    + "PRIMARY KEY (id),"
                    + "KEY idx_operator_created (operator_id, created_at),"
                    + "KEY idx_created (created_at),"
                    + "KEY idx_target (target_type, target_id),"
                    + "KEY idx_moderation_log_status_created (status, created_at))");
            for (String sql : V47_STATEMENTS) {
                st.execute(sql);
            }
        }

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("h2", new JdbcTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        // 手工装配（非 Spring 容器）必须显式补上雪花 ID 生成器（recordExportAudit 的 MP insert 要用）
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        configuration.addInterceptor(interceptor);
        configuration.addMapper(ModerationLogMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);

        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.findBriefs(any())).thenReturn(Map.of(9L,
                new UserBrief(9L, "admin", "管理员", null, "ADMIN")));
        service = new ModerationLogServiceImpl(session.getMapper(ModerationLogMapper.class), userFacade,
                Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void targetFiltersHitPreciselyIncludingGovernanceOnlyTypes() throws Exception {
        insert(1L, 9L, "ANNOUNCEMENT_PUBLISH", "ANNOUNCEMENT", 10L, "SUCCESS", null, NOW.minusMinutes(1));
        insert(2L, 9L, "BOARD_DEACTIVATE", "BOARD", 10L, "SUCCESS", null, NOW.minusMinutes(2));
        insert(3L, 9L, "ANNOUNCEMENT_DELETE", "ANNOUNCEMENT", 11L, "SUCCESS", null, NOW.minusMinutes(3));

        PageResult<AdminLogItem> announcement = service.adminPage(
                AdminLogQuery.of(null, null, "ANNOUNCEMENT", 10L, null, null, null), 1, 10);
        assertThat(announcement.total()).isEqualTo(1);
        assertThat(announcement.list()).singleElement()
                .satisfies(item -> assertThat(item.id()).isEqualTo(1L));

        PageResult<AdminLogItem> board = service.adminPage(
                AdminLogQuery.of(null, null, "BOARD", 10L, null, null, null), 1, 10);
        assertThat(board.total()).isEqualTo(1);
        assertThat(board.list()).singleElement()
                .satisfies(item -> assertThat(item.id()).isEqualTo(2L));
    }

    @Test
    void statusFilterDefaultsToSuccessButAllPassesReconciliationRows() throws Exception {
        insert(10L, 9L, "POST_HIDE", "POST", 20L, "SUCCESS", null, NOW.minusMinutes(1));
        insert(11L, 9L, "POST_HIDE", "POST", 21L, "FAILED", "目标不存在", NOW.minusMinutes(2));
        insert(12L, 9L, "POST_HIDE", "POST", 22L, "UNKNOWN", "超时未知", NOW.minusMinutes(3));

        PageResult<AdminLogItem> defaults = service.adminPage(
                AdminLogQuery.of(null, null, "POST", 20L, null, null, null), 1, 10);
        assertThat(defaults.total()).isEqualTo(1);
        assertThat(defaults.list()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(10L);
            assertThat(item.status()).isEqualTo("SUCCESS");
            assertThat(item.error()).isNull();
        });

        PageResult<AdminLogItem> failed = service.adminPage(
                AdminLogQuery.of(null, null, null, null, "UNKNOWN", null, null), 1, 10);
        assertThat(failed.total()).isEqualTo(1);
        assertThat(failed.list()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(12L);
            assertThat(item.error()).isEqualTo("超时未知");
        });

        PageResult<AdminLogItem> all = service.adminPage(
                AdminLogQuery.of(null, null, null, null, "ALL", null, null), 1, 10);
        assertThat(all.total()).isEqualTo(3);
    }

    @Test
    void fromToWindowFiltersInclusively() throws Exception {
        insert(20L, 9L, "TAG_RENAME", "TAG", 1L, "SUCCESS", null, NOW.minusMinutes(1));
        insert(21L, 9L, "TAG_MERGE", "TAG", 2L, "SUCCESS", null, NOW.minusMinutes(5));
        insert(22L, 9L, "TAG_DELETE", "TAG", 3L, "SUCCESS", null, NOW.minusMinutes(10));

        PageResult<AdminLogItem> window = service.adminPage(
                AdminLogQuery.of(null, null, null, null, null, NOW.minusMinutes(5), NOW.minusMinutes(1)), 1, 10);
        assertThat(window.total()).isEqualTo(2);
        assertThat(window.list()).extracting(AdminLogItem::id).containsExactly(20L, 21L);
    }

    @Test
    void exportCursorPagesBackwardByIdDescUntilExhausted() throws Exception {
        for (long id = 30; id <= 36; id++) {
            insert(id, 9L, "POST_HIDE", "POST", 20L, "SUCCESS", null, NOW.minusMinutes(37 - id));
        }

        List<AdminLogItem> batch1 = service.exportBatch(AdminLogQuery.of(null, null, null, null, null, null, null),
                null, 3);
        assertThat(batch1).extracting(AdminLogItem::id).containsExactly(36L, 35L, 34L);

        List<AdminLogItem> batch2 = service.exportBatch(AdminLogQuery.of(null, null, null, null, null, null, null),
                34L, 3);
        assertThat(batch2).extracting(AdminLogItem::id).containsExactly(33L, 32L, 31L);

        List<AdminLogItem> batch3 = service.exportBatch(AdminLogQuery.of(null, null, null, null, null, null, null),
                31L, 3);
        assertThat(batch3).extracting(AdminLogItem::id).containsExactly(30L);

        List<AdminLogItem> batch4 = service.exportBatch(AdminLogQuery.of(null, null, null, null, null, null, null),
                30L, 3);
        assertThat(batch4).isEmpty();
    }

    @Test
    void countForExportHonorsFiltersAndDefaultThirtyDayWindow() throws Exception {
        insert(40L, 9L, "POST_HIDE", "POST", 20L, "SUCCESS", null, NOW.minusDays(1));
        insert(41L, 9L, "POST_HIDE", "POST", 21L, "SUCCESS", null, NOW.minusDays(40));
        insert(42L, 9L, "USER_BAN", "USER", 7L, "SUCCESS", null, NOW.minusDays(1));

        AdminLogQuery query = AdminLogQuery.of(null, null, null, null, null, null, null);
        // 缺省窗口 = 近 30 天（固定 Clock）：40 天前的行不算
        assertThat(service.countForExport(query)).isEqualTo(2);
        assertThat(service.countForExport(AdminLogQuery.of(null, null, "USER", 7L, null, null, null))).isEqualTo(1);
    }

    @Test
    void exportWindowBeyondNinetyDaysIsRejected() throws Exception {
        assertThatThrownBy(() -> service.countForExport(
                AdminLogQuery.of(null, null, null, null, null, NOW.minusDays(91), NOW)))
                .isInstanceOf(BizException.class)
                .hasMessage("导出时间跨度不得超过 90 天，请缩小时间范围分批导出")
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(com.stellarloft.common.api.ErrorCode.VALIDATION_FAILED));
    }

    @Test
    void exportAuditRowIsRecordedAsLogTargetWithZeroId() {
        service.recordExportAudit(9L, "导出治理日志 5 行");

        // MP insert 走雪花 ID 生成器，用全表查询取回该行
        List<ModerationLog> rows = session.getMapper(ModerationLogMapper.class).selectList(null);
        assertThat(rows).hasSize(1);
        ModerationLog row = rows.get(0);
        assertThat(row.getAction()).isEqualTo("ADMIN_LOG_EXPORT");
        assertThat(row.getTargetType()).isEqualTo("LOG");
        assertThat(row.getTargetId()).isZero();
        assertThat(row.getStatus()).isEqualTo("SUCCESS");
        assertThat(row.getDetail()).contains("导出治理日志 5 行");
    }

    @Test
    void markSuccessWithDetailUpdatesStatusAndDetailAtomically() {
        // begin() 返回行 ID（雪花生成），selectById 可直接取回
        Long id = service.begin(9L, ModerationAction.USER_DISABLE, "USER", 20L, "pending detail");

        service.markSuccess(id, "人工调分 nominal=-50（实际 applied=-10）：测试");

        ModerationLog row = session.getMapper(ModerationLogMapper.class).selectById(id);
        assertThat(row.getStatus()).isEqualTo("SUCCESS");
        assertThat(row.getDetail()).isEqualTo("人工调分 nominal=-50（实际 applied=-10）：测试");
        assertThat(row.getError()).isNull();
    }

    @Test
    void announcementAutoPublishRowFiltersBySystemOperatorAndRendersSystemSummary() throws Exception {
        // 定时发布任务写入的系统审计行：operator_id = 0（SystemOperator.ID 约定）
        insert(50L, SystemOperator.ID, "ANNOUNCEMENT_AUTO_PUBLISH", "ANNOUNCEMENT", 30L, "SUCCESS",
                null, NOW.minusMinutes(1));
        insert(51L, 9L, "ANNOUNCEMENT_PUBLISH", "ANNOUNCEMENT", 30L, "SUCCESS", null, NOW.minusMinutes(2));

        PageResult<AdminLogItem> systemRows = service.adminPage(
                AdminLogQuery.of(null, SystemOperator.ID, null, null, null, null, null), 1, 10);
        assertThat(systemRows.total()).isEqualTo(1);
        assertThat(systemRows.list()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(50L);
            assertThat(item.action()).isEqualTo("ANNOUNCEMENT_AUTO_PUBLISH");
            // 系统操作人不反查用户：展示层渲染成固定昵称「系统自动」
            assertThat(item.operator().nickname()).isEqualTo(SystemOperator.DISPLAY_NAME);
        });

        // 人类操作人行不被 operatorId=0 的筛选误伤
        PageResult<AdminLogItem> humanRows = service.adminPage(
                AdminLogQuery.of(null, 9L, null, null, null, null, null), 1, 10);
        assertThat(humanRows.total()).isEqualTo(1);
        assertThat(humanRows.list()).singleElement()
                .satisfies(item -> assertThat(item.operator().nickname()).isEqualTo("管理员"));
    }

    private void insert(long id, long operatorId, String action, String targetType, long targetId,
            String status, String error, LocalDateTime createdAt) throws SQLException {
        String sql = "INSERT INTO t_moderation_log "
                + "(id, operator_id, action, target_type, target_id, detail, status, error, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = dataSource.getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, id);
            ps.setLong(2, operatorId);
            ps.setString(3, action);
            ps.setString(4, targetType);
            ps.setLong(5, targetId);
            ps.setNull(6, Types.VARCHAR);
            ps.setString(7, status);
            ps.setString(8, error);
            ps.setObject(9, createdAt);
            ps.executeUpdate();
        }
    }
}

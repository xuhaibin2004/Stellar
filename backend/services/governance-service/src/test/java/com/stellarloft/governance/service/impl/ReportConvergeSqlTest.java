package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.stellarloft.governance.client.UserFacade;
import com.stellarloft.governance.domain.service.ModerationTargetRegistry;
import com.stellarloft.governance.dto.ResolveReportRequest;
import com.stellarloft.governance.entity.Report;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.governance.map.ReportMapper;
import com.stellarloft.governance.service.ModerationService;
import com.stellarloft.governance.support.ReportRateLimiter;
import com.stellarloft.governance.vo.AdminReportItem;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.moderation.api.AuditRecorder;
import com.stellarloft.moderation.api.ModerationAction;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.MyBatisExceptionTranslator;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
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
 * 举报受理收敛（同目标 PENDING 自动收敛 + 联动收敛）的 <b>真实 SQL</b> 验证
 * （H2 {@code MODE=MySQL} + 真实 MyBatis-Plus，与生产同口径）。
 *
 * <p>重点验证 Mockito 覆盖不了的语义：{@code lockPendingByTarget} 的
 * {@code WHERE target_type=? AND target_id=? AND status='PENDING' AND id<>? ORDER BY id ASC LIMIT ? FOR UPDATE}
 * 在 H2 下逐字可执行且按 id 升序返回；短事务条件更新 + 批量收敛在同一事务内真实落库；
 * 收敛行的 handle_note / handled_by / 状态与审计行、事件数量一一对应。
 *
 * <p>建表 = {@code V5__init_moderation.sql} 的 t_report <b>CREATE TABLE 逐字</b>
 * （含 ENGINE / CHARSET / COLLATE 与列注释；仅去掉 4 个索引级
 * {@code COMMENT '...'} 子句——H2 2.3.232 MODE=MySQL 不解析索引级注释，其余逐字保留），
 * 随后<b>逐字执行 {@code V49__report_converge_index.sql} 中 t_report 的语句</b>：
 * 兼做迁移 DDL 在 H2 MODE=MySQL 下的语法回归。迁移 SQL 改动时必须同步更新
 * {@link #V49_REPORT_INDEX_STATEMENTS}。
 *
 * <p>不回放 V28 的 {@code uk_pending_report} 虚拟生成列：H2 对
 * {@code GENERATED ... VIRTUAL} 的兼容性存疑，且收敛验证不依赖该唯一键
 * （「同一用户同目标仅一条 PENDING」由应用层预检查保证）。
 */
class ReportConvergeSqlTest {

    private static final long OPERATOR_ID = 1L;

    /** V49__report_converge_index.sql 中 t_report 语句的逐字副本（去掉注释与分号；与迁移文件逐字同步） */
    private static final String[] V49_REPORT_INDEX_STATEMENTS = {
            "ALTER TABLE t_report ADD INDEX idx_report_target_status_id (target_type, target_id, status, id)"};

    private JdbcTemplate jdbc;
    private ReportMapper reportMapper;
    private AuditRecorder auditRecorder;
    private ApplicationEventPublisher eventPublisher;
    private ReportServiceImpl service;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:report_converge_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        createSchema();

        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment(
                "h2", new SpringManagedTransactionFactory(), dataSource));
        configuration.setMapUnderscoreToCamelCase(true);
        // 手工装配（非 Spring 容器）必须显式补上雪花 ID 生成器（MP insert 的 @TableId 要用）
        GlobalConfig globalConfig = GlobalConfigUtils.defaults();
        globalConfig.setIdentifierGenerator(new DefaultIdentifierGenerator());
        GlobalConfigUtils.setGlobalConfig(configuration, globalConfig);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
        configuration.addInterceptor(interceptor);
        configuration.addMapper(ReportMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        // SqlSessionTemplate + SpringManagedTransactionFactory：mapper 调用随 TransactionTemplate 入短事务（FOR UPDATE 生效）
        SqlSessionTemplate session = new SqlSessionTemplate(factory, ExecutorType.SIMPLE,
                new MyBatisExceptionTranslator(dataSource, true));
        reportMapper = session.getMapper(ReportMapper.class);

        UserFacade userFacade = mock(UserFacade.class);
        when(userFacade.requireActiveUser(OPERATOR_ID))
                .thenReturn(new UserBrief(OPERATOR_ID, "admin", "管理员", null, "ADMIN"));
        when(userFacade.findBriefs(any())).thenReturn(Map.of());
        auditRecorder = mock(AuditRecorder.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        TransactionTemplate transactionTemplate =
                new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        service = new ReportServiceImpl(reportMapper, mock(ModerationTargetRegistry.class), userFacade,
                mock(ReportRateLimiter.class), auditRecorder, eventPublisher, transactionTemplate,
                mock(ModerationService.class));
    }

    private void createSchema() {
        // V5__init_moderation.sql 的 t_report CREATE TABLE 逐字（含 ENGINE / CHARSET / COLLATE 与列注释；
        // 仅去掉 4 个索引级 COMMENT 子句：H2 2.3.232 MODE=MySQL 不解析索引级注释）
        jdbc.execute("CREATE TABLE t_report\n"
                + "(\n"
                + "    id               BIGINT       NOT NULL COMMENT '雪花 ID',\n"
                + "    reporter_id      BIGINT       NOT NULL COMMENT '举报人用户 ID',\n"
                + "    target_type      VARCHAR(16)  NOT NULL COMMENT 'POST / COMMENT / QUESTION / ANSWER / USER',\n"
                + "    target_id        BIGINT       NOT NULL COMMENT '目标 ID',\n"
                + "    context_id       BIGINT       NULL COMMENT '跳转父内容：评论→帖子 ID；回答→问题 ID；其余 NULL',\n"
                + "    target_author_id BIGINT       NULL COMMENT '目标作者 / 被举报用户 ID（快照）',\n"
                + "    target_title     VARCHAR(200) NULL COMMENT '目标摘要快照：标题 / 评论与回答前 80 字 / 用户昵称',\n"
                + "    reason           VARCHAR(24)  NOT NULL COMMENT 'SPAM / ADVERTISEMENT / ABUSE / PORNOGRAPHY / ILLEGAL / OTHER',\n"
                + "    description      VARCHAR(500) NULL COMMENT '举报补充说明（trim 后为空存 NULL）',\n"
                + "    status           VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / ACCEPTED / REJECTED',\n"
                + "    handled_by       BIGINT       NULL COMMENT '处理人用户 ID',\n"
                + "    handled_at       DATETIME     NULL COMMENT '处理时间',\n"
                + "    handle_note      VARCHAR(500) NULL COMMENT '处理备注',\n"
                + "    created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',\n"
                + "    updated_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',\n"
                + "    PRIMARY KEY (id),\n"
                + "    KEY idx_status_created (status, created_at),\n"
                + "    KEY idx_target (target_type, target_id),\n"
                + "    KEY idx_reporter_created (reporter_id, created_at),\n"
                + "    KEY idx_handled_by (handled_by)\n"
                + ") ENGINE = InnoDB\n"
                + "  DEFAULT CHARSET = utf8mb4\n"
                + "  COLLATE = utf8mb4_0900_ai_ci COMMENT ='举报工单'");
        for (String sql : V49_REPORT_INDEX_STATEMENTS) {
            jdbc.execute(sql);
        }
    }

    /** 同目标（POST:999）种子举报：target_author_id=99（与操作人 1 不同，ADMIN 放行） */
    private void seedReport(long id, long reporterId, String status) {
        jdbc.update("INSERT INTO t_report (id, reporter_id, target_type, target_id, context_id, "
                        + "target_author_id, target_title, reason, description, status) "
                        + "VALUES (?, ?, 'POST', 999, NULL, 99, 'bad post', 'SPAM', NULL, ?)",
                id, reporterId, status);
    }

    @Test
    void lockPendingByTargetReturnsPendingRowsInIdOrder() {
        seedReport(11L, 100L, "PENDING");
        seedReport(12L, 101L, "PENDING");
        seedReport(13L, 102L, "PENDING");
        seedReport(14L, 103L, "REJECTED");

        // 3 行 PENDING 按 id 升序；REJECTED 行不返回
        List<Report> rows = reportMapper.lockPendingByTarget("POST", 999L, 0L, 1000);
        assertThat(rows).extracting(Report::getId).containsExactly(11L, 12L, 13L);
        assertThat(rows).allMatch(row -> "PENDING".equals(row.getStatus()));

        // excludeId 生效：主工单自身被排除
        List<Report> excluded = reportMapper.lockPendingByTarget("POST", 999L, 12L, 1000);
        assertThat(excluded).extracting(Report::getId).containsExactly(11L, 13L);
    }

    @Test
    void resolveConvergesSameTargetPendingReportsInRealSql() {
        seedReport(11L, 100L, "PENDING");
        seedReport(12L, 101L, "PENDING");
        seedReport(13L, 102L, "PENDING");

        AdminReportItem item = service.resolve(OPERATOR_ID, 11L, new ResolveReportRequest("ACCEPTED", "确有违规"));

        assertThat(item.id()).isEqualTo(11L);
        assertThat(item.status()).isEqualTo("ACCEPTED");
        // 12 / 13 真实落库收敛：status 与 handled_by
        assertThat(jdbc.queryForObject("SELECT status FROM t_report WHERE id = 12", String.class))
                .isEqualTo("ACCEPTED");
        assertThat(jdbc.queryForObject("SELECT status FROM t_report WHERE id = 13", String.class))
                .isEqualTo("ACCEPTED");
        assertThat(jdbc.queryForObject("SELECT handled_by FROM t_report WHERE id = 12", Long.class))
                .isEqualTo(OPERATOR_ID);
        assertThat(jdbc.queryForObject("SELECT handled_by FROM t_report WHERE id = 13", Long.class))
                .isEqualTo(OPERATOR_ID);
        // 收敛备注：主工单备注优先（resolveCore 语义：hasText(note) ? note : 收敛标记）
        assertThat(jdbc.queryForObject("SELECT handle_note FROM t_report WHERE id = 12", String.class))
                .isEqualTo("确有违规");
        // 审计：REPORT_RESOLVE 带 [converged=2]；REPORT_AUTO_CONVERGE 落内容目标（POST:999）
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(auditRecorder).record(eq(OPERATOR_ID), eq(ModerationAction.REPORT_RESOLVE), eq("REPORT"),
                eq(11L), detail.capture());
        assertThat(detail.getValue()).isEqualTo("确有违规 [converged=2]");
        ArgumentCaptor<String> convergeDetail = ArgumentCaptor.forClass(String.class);
        verify(auditRecorder).record(eq(OPERATOR_ID), eq(ModerationAction.REPORT_AUTO_CONVERGE), eq("POST"),
                eq(999L), convergeDetail.capture());
        assertThat(convergeDetail.getValue()).contains("count=2");
        // 事件 3 条：主工单 + 收敛工单逐条（reportId 各异）
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(3)).publishEvent(events.capture());
        assertThat(events.getAllValues().stream()
                .map(ReportResolvedEvent.class::cast)
                .map(ReportResolvedEvent::reportId))
                .containsExactly(11L, 12L, 13L);
    }

    @Test
    void resolveRejectWithoutConvergeFlag() {
        seedReport(11L, 100L, "PENDING");
        seedReport(12L, 101L, "PENDING");
        seedReport(13L, 102L, "PENDING");

        service.resolve(OPERATOR_ID, 11L, new ResolveReportRequest("REJECTED", "不构成违规", false, null));

        // 仅主行被驳回，其余仍 PENDING；无收敛审计
        assertThat(jdbc.queryForObject("SELECT status FROM t_report WHERE id = 11", String.class))
                .isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT status FROM t_report WHERE id = 12", String.class))
                .isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT status FROM t_report WHERE id = 13", String.class))
                .isEqualTo("PENDING");
        verify(auditRecorder, never()).record(any(), eq(ModerationAction.REPORT_AUTO_CONVERGE),
                any(), any(), any());
        verify(eventPublisher, times(1)).publishEvent(any(ReportResolvedEvent.class));
    }

    @Test
    void convergeByTargetModerationMarksAllPendingAccepted() {
        seedReport(12L, 101L, "PENDING");
        seedReport(13L, 102L, "PENDING");

        int converged = service.convergeByTargetModeration(OPERATOR_ID, "POST", 999L, "涉黄清理");

        assertThat(converged).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM t_report WHERE id = 12", String.class))
                .isEqualTo("ACCEPTED");
        assertThat(jdbc.queryForObject("SELECT status FROM t_report WHERE id = 13", String.class))
                .isEqualTo("ACCEPTED");
        // handle_note 带处置原因
        assertThat(jdbc.queryForObject("SELECT handle_note FROM t_report WHERE id = 12", String.class))
                .isEqualTo("目标内容已被管理员处置，关联举报自动受理收敛：涉黄清理");
        assertThat(jdbc.queryForObject("SELECT handle_note FROM t_report WHERE id = 13", String.class))
                .contains("涉黄清理");
        // 审计落内容目标 + 2 条受理事件
        ArgumentCaptor<String> convergeDetail = ArgumentCaptor.forClass(String.class);
        verify(auditRecorder).record(eq(OPERATOR_ID), eq(ModerationAction.REPORT_AUTO_CONVERGE), eq("POST"),
                eq(999L), convergeDetail.capture());
        assertThat(convergeDetail.getValue()).contains("count=2");
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(2)).publishEvent(events.capture());
        assertThat(events.getAllValues().stream()
                .map(ReportResolvedEvent.class::cast)
                .map(ReportResolvedEvent::reportId))
                .containsExactly(12L, 13L);
    }

    @Test
    void resolveConvergedNoteFallsBackToMarkerWhenNoteBlank() {
        seedReport(11L, 100L, "PENDING");
        seedReport(12L, 101L, "PENDING");

        service.resolve(OPERATOR_ID, 11L, new ResolveReportRequest("ACCEPTED", null));

        // 主工单 handle_note 允许 null；收敛行回退为收敛标记备注
        assertThat(jdbc.queryForObject("SELECT handle_note FROM t_report WHERE id = 11", String.class))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT handle_note FROM t_report WHERE id = 12", String.class))
                .isEqualTo("同目标关联举报自动收敛（主工单 #11）");
        assertThat(jdbc.queryForObject("SELECT status FROM t_report WHERE id = 12", String.class))
                .isEqualTo("ACCEPTED");
    }
}

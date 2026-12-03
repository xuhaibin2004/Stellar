package com.stellarloft.governance.map;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.stellarloft.governance.entity.Appeal;
import com.stellarloft.governance.entity.ModerationLog;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AppealMapper} 的 <b>真实 SQL</b> 验证（H2 {@code MODE=MySQL} + 真实 MyBatis-Plus，与生产同口径）。
 *
 * <p>重点验证 Mockito 覆盖不了的语义：
 * <ul>
 *   <li>V55 的 {@code CREATE TABLE t_appeal} 在 H2 {@code MODE=MySQL} 下逐字可执行；</li>
 *   <li>{@code uk_appeal_active_guard} 对 {@code pending_guard} 的 NULL 视为不冲突
 *       （在途只能一条，终态后可再插）；</li>
 *   <li>全部状态流转是「条件更新 + 影响行数」CAS，0 行即失败；</li>
 *   <li>{@code releaseStaleProcessing} 不带 {@code LIMIT} / {@code ORDER BY}，H2 可执行；</li>
 *   <li>{@code countRecentByTarget} 不统计 WITHDRAWN；</li>
 *   <li>{@code ModerationLogMapper#findLatestSuccess} 的 {@code <foreach>} 展开在 H2 下可执行。</li>
 * </ul>
 *
 * <p>建表 = {@code V55__appeal_system.sql} 的 {@code CREATE TABLE} 逐字（含 ENGINE / CHARSET /
 * COLLATE 与列注释；V55 本来就没有索引级 COMMENT，无需裁剪）。迁移 SQL 改动时必须同步更新
 * {@link #createSchema()}。
 */
class AppealMapperTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 3, 1, 12, 0, 0);

    private JdbcTemplate jdbc;
    private AppealMapper appealMapper;
    private ModerationLogMapper moderationLogMapper;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:appeal_mapper_" + UUID.randomUUID()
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
        configuration.addMapper(AppealMapper.class);
        configuration.addMapper(ModerationLogMapper.class);
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        SqlSessionTemplate session = new SqlSessionTemplate(factory, ExecutorType.SIMPLE,
                new MyBatisExceptionTranslator(dataSource, true));
        appealMapper = session.getMapper(AppealMapper.class);
        moderationLogMapper = session.getMapper(ModerationLogMapper.class);
    }

    /**
     * V55__appeal_system.sql 的 t_appeal CREATE TABLE 逐字副本（仅去掉末尾分号）。
     *
     * <p>防漂移基线由 content-service 的 {@code V55AppealSystemMigrationTest} 保证——它直接读取并执行
     * 迁移脚本原文（跨模块拿不到本模块 classpath 的脚本，只能在此保留副本）。修改 V55 时必须同步本副本，
     * 否则本类会先在 H2 上炸出来。
     */
    private void createSchema() {
        jdbc.execute("CREATE TABLE t_appeal\n"
                + "(\n"
                + "    id                 BIGINT        NOT NULL COMMENT '雪花主键',\n"
                + "    applicant_id       BIGINT        NOT NULL COMMENT '申诉人用户 ID',\n"
                + "    appeal_type        VARCHAR(24)   NOT NULL COMMENT 'USER_BAN / USER_MUTE / CONTENT_HIDE / CONTENT_REJECT / CONTENT_DELETE',\n"
                + "    target_type        VARCHAR(16)   NOT NULL COMMENT 'USER / POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT',\n"
                + "    target_id          BIGINT        NOT NULL COMMENT '申诉目标 ID（账号类为 applicant_id，内容类为内容 ID）',\n"
                + "    context_id         BIGINT        NULL COMMENT '跳转父内容 ID（评论→帖子，回答/问题评论→问题，其余 NULL）',\n"
                + "    target_title       VARCHAR(200)  NULL COMMENT '提交时目标摘要快照（标题/前80字/昵称）',\n"
                + "    origin_log_id      BIGINT        NULL COMMENT '关联的最近一条原治理审计日志 ID（t_moderation_log.id）',\n"
                + "    origin_operator_id BIGINT        NULL COMMENT '原处置/处罚操作人 ID（用于回避校验）',\n"
                + "    origin_reason      VARCHAR(255)  NULL COMMENT '提交时原处罚/驳回原因快照',\n"
                + "    reason             VARCHAR(1000) NOT NULL COMMENT '用户申诉理由（10-1000 字）',\n"
                + "    evidence_urls      TEXT          NULL COMMENT '可选举证链接/内部路径 JSON 数组（最多 5 条，严禁存外链 XSS）',\n"
                + "    status             VARCHAR(16)   NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / PROCESSING / APPROVED / REJECTED / WITHDRAWN',\n"
                + "    pending_guard      BIGINT        NULL COMMENT '并发防重卫兵：PENDING/PROCESSING 时填 1，终态置 NULL（配合唯一索引保证同目标仅 1 条在途）',\n"
                + "    handled_by         BIGINT        NULL COMMENT '审理人用户 ID',\n"
                + "    handled_at         DATETIME      NULL COMMENT '审理完成时间',\n"
                + "    handle_note        VARCHAR(255)  NULL COMMENT '审理结论说明（驳回必填 1-255 字，通过可选）',\n"
                + "    restoration_status VARCHAR(24)   NULL COMMENT '联动恢复结果：NONE / RESTORED / ALREADY_RESTORED / MANUAL_REQUIRED / FAILED',\n"
                + "    created_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间',\n"
                + "    updated_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',\n"
                + "    PRIMARY KEY (id),\n"
                + "    UNIQUE KEY uk_appeal_active_guard (applicant_id, appeal_type, target_type, target_id, pending_guard),\n"
                + "    KEY idx_appeal_status_created (status, created_at, id),\n"
                + "    KEY idx_appeal_applicant_created (applicant_id, created_at, id),\n"
                + "    KEY idx_appeal_target (target_type, target_id, status),\n"
                + "    KEY idx_appeal_type_status_created (appeal_type, status, created_at)\n"
                + ") ENGINE = InnoDB\n"
                + "  DEFAULT CHARSET = utf8mb4\n"
                + "  COLLATE = utf8mb4_0900_ai_ci COMMENT ='用户申诉工单表'");

        // V5__init_moderation.sql 的 t_moderation_log + V34 的 status / error 两列（origin 快照查询用）
        jdbc.execute("CREATE TABLE t_moderation_log\n"
                + "(\n"
                + "    id          BIGINT       NOT NULL COMMENT '雪花 ID',\n"
                + "    operator_id BIGINT       NOT NULL COMMENT '操作人用户 ID',\n"
                + "    action      VARCHAR(32)  NOT NULL COMMENT '治理动作',\n"
                + "    target_type VARCHAR(16)  NOT NULL COMMENT '目标类型',\n"
                + "    target_id   BIGINT       NOT NULL COMMENT '目标 ID',\n"
                + "    detail      VARCHAR(500) NULL COMMENT '原因 / 备注 / 结果摘要',\n"
                + "    status      VARCHAR(16)  NOT NULL DEFAULT 'SUCCESS' COMMENT 'PENDING / SUCCESS / FAILED / UNKNOWN',\n"
                + "    error       VARCHAR(255) NULL COMMENT '失败/未知原因',\n"
                + "    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',\n"
                + "    PRIMARY KEY (id),\n"
                + "    KEY idx_target (target_type, target_id)\n"
                + ") ENGINE = InnoDB\n"
                + "  DEFAULT CHARSET = utf8mb4\n"
                + "  COLLATE = utf8mb4_0900_ai_ci COMMENT ='治理操作日志'");
    }

    // ===== 种子 =====

    private Appeal newAppeal(long id, long applicantId, String appealType, String targetType, long targetId,
                             String status, Long pendingGuard) {
        Appeal appeal = new Appeal();
        appeal.setId(id);
        appeal.setApplicantId(applicantId);
        appeal.setAppealType(appealType);
        appeal.setTargetType(targetType);
        appeal.setTargetId(targetId);
        appeal.setTargetTitle("标题快照");
        appeal.setReason("这是申诉理由，长度足够十个字以上");
        appeal.setStatus(status);
        appeal.setPendingGuard(pendingGuard);
        return appeal;
    }

    private void seed(long id, long applicantId, String appealType, String targetType, long targetId,
                      String status, Long pendingGuard, LocalDateTime updatedAt) {
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, target_title, "
                        + "reason, status, pending_guard, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, '标题快照', '这是申诉理由，长度足够十个字以上', ?, ?, ?, ?)",
                id, applicantId, appealType, targetType, targetId, status, pendingGuard, NOW, updatedAt);
    }

    private String statusOf(long id) {
        return jdbc.queryForObject("SELECT status FROM t_appeal WHERE id = ?", String.class, id);
    }

    // ===== ① 唯一键：在途仅一条，终态后可再插 =====

    @Test
    void activeGuardUniqueKeyBlocksSecondInFlightAppealAndReleasesAfterTerminal() {
        appealMapper.insert(newAppeal(1L, 100L, "CONTENT_HIDE", "POST", 999L, "PENDING", 1L));

        // 同一 (applicant, appealType, targetType, targetId) 再来一条在途：唯一键冲突
        assertThatThrownBy(() -> appealMapper.insert(
                newAppeal(2L, 100L, "CONTENT_HIDE", "POST", 999L, "PENDING", 1L)))
                .isInstanceOf(DuplicateKeyException.class);

        // 置终态（pending_guard = NULL）后可再插——NULL 不参与唯一性
        assertThat(appealMapper.withdraw(1L, 100L, "用户主动撤回", NOW)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT pending_guard FROM t_appeal WHERE id = 1", Long.class)).isNull();
        appealMapper.insert(newAppeal(2L, 100L, "CONTENT_HIDE", "POST", 999L, "PENDING", 1L));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM t_appeal WHERE status = 'PENDING'", Integer.class))
                .isEqualTo(1);
    }

    // ===== ② claimForProcessing：仅首次 1 =====

    @Test
    void claimForProcessingWinsOnlyOnce() {
        seed(11L, 100L, "USER_MUTE", "USER", 100L, "PENDING", 1L, NOW);

        assertThat(appealMapper.claimForProcessing(11L, 7L, NOW)).isEqualTo(1);
        assertThat(statusOf(11L)).isEqualTo("PROCESSING");
        assertThat(jdbc.queryForObject("SELECT handled_by FROM t_appeal WHERE id = 11", Long.class))
                .isEqualTo(7L);

        // 已被接管：第二个管理员拿到 0 行
        assertThat(appealMapper.claimForProcessing(11L, 8L, NOW)).isZero();
        assertThat(jdbc.queryForObject("SELECT handled_by FROM t_appeal WHERE id = 11", Long.class))
                .isEqualTo(7L);
    }

    // ===== ③ markApproved：仅 PROCESSING 命中，并清空 pending_guard =====

    @Test
    void markApprovedOnlyHitsProcessingRowsAndClearsPendingGuard() {
        seed(21L, 100L, "CONTENT_HIDE", "POST", 999L, "PENDING", 1L, NOW);
        // PENDING 状态直接 markApproved：0 行（必须先进 PROCESSING）
        assertThat(appealMapper.markApproved(21L, 7L, "通过", "RESTORED", NOW)).isZero();

        appealMapper.claimForProcessing(21L, 7L, NOW);
        assertThat(appealMapper.markApproved(21L, 7L, "通过", "RESTORED", NOW)).isEqualTo(1);

        assertThat(statusOf(21L)).isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("SELECT restoration_status FROM t_appeal WHERE id = 21", String.class))
                .isEqualTo("RESTORED");
        assertThat(jdbc.queryForObject("SELECT pending_guard FROM t_appeal WHERE id = 21", Long.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT handle_note FROM t_appeal WHERE id = 21", String.class))
                .isEqualTo("通过");
        // 幂等：再来一次 0 行
        assertThat(appealMapper.markApproved(21L, 7L, "通过", "RESTORED", NOW)).isZero();
    }

    // ===== ④ markRejected：单步 CAS + restoration_status 固定 NONE =====

    @Test
    void markRejectedOnlyHitsPendingRows() {
        seed(31L, 100L, "CONTENT_REJECT", "ANSWER", 555L, "PENDING", 1L, NOW);
        assertThat(appealMapper.markRejected(31L, 9L, "证据不足", NOW)).isEqualTo(1);
        assertThat(statusOf(31L)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT restoration_status FROM t_appeal WHERE id = 31", String.class))
                .isEqualTo("NONE");
        assertThat(jdbc.queryForObject("SELECT pending_guard FROM t_appeal WHERE id = 31", Long.class)).isNull();
        // 已驳回：再驳回 0 行
        assertThat(appealMapper.markRejected(31L, 9L, "证据不足", NOW)).isZero();
    }

    // ===== ⑤ withdraw：仅本人 + 仅 PENDING =====

    @Test
    void withdrawRequiresOwnerAndPendingStatus() {
        seed(41L, 100L, "CONTENT_HIDE", "POST", 777L, "PENDING", 1L, NOW);

        // 非本人：0 行
        assertThat(appealMapper.withdraw(41L, 999L, "用户主动撤回", NOW)).isZero();
        assertThat(statusOf(41L)).isEqualTo("PENDING");

        // 本人 PENDING：1 行
        assertThat(appealMapper.withdraw(41L, 100L, "用户主动撤回", NOW)).isEqualTo(1);
        assertThat(statusOf(41L)).isEqualTo("WITHDRAWN");
        assertThat(jdbc.queryForObject("SELECT handle_note FROM t_appeal WHERE id = 41", String.class))
                .isEqualTo("用户主动撤回");

        // 已撤回：再撤回 0 行
        assertThat(appealMapper.withdraw(41L, 100L, "用户主动撤回", NOW)).isZero();
    }

    // ===== ⑥ rollbackToPending 与 releaseStaleProcessing =====

    @Test
    void rollbackToPendingKeepsGuardAndClearsHandler() {
        seed(51L, 100L, "USER_BAN", "USER", 100L, "PROCESSING", 1L, NOW);
        jdbc.update("UPDATE t_appeal SET handled_by = 7 WHERE id = 51");

        assertThat(appealMapper.rollbackToPending(51L, NOW)).isEqualTo(1);
        assertThat(statusOf(51L)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT handled_by FROM t_appeal WHERE id = 51", Long.class)).isNull();
        // 在途哨兵保持 1：唯一键继续占位
        assertThat(jdbc.queryForObject("SELECT pending_guard FROM t_appeal WHERE id = 51", Long.class))
                .isEqualTo(1L);
    }

    @Test
    void releaseStaleProcessingOnlyHitsTimedOutRows() {
        LocalDateTime stale = NOW.minusMinutes(10);
        LocalDateTime fresh = NOW.minusMinutes(1);
        seed(61L, 100L, "CONTENT_HIDE", "POST", 1L, "PROCESSING", 1L, stale);
        seed(62L, 101L, "CONTENT_HIDE", "POST", 2L, "PROCESSING", 1L, fresh);
        seed(63L, 102L, "CONTENT_HIDE", "POST", 3L, "PENDING", 1L, stale);

        int reset = appealMapper.releaseStaleProcessing(NOW.minusMinutes(5), NOW);

        assertThat(reset).isEqualTo(1);
        assertThat(statusOf(61L)).isEqualTo("PENDING");
        // 未超时 / 非 PROCESSING 的行不动
        assertThat(statusOf(62L)).isEqualTo("PROCESSING");
        assertThat(statusOf(63L)).isEqualTo("PENDING");
    }

    // ===== ⑦ countRecentByTarget：只统计 APPROVED / REJECTED =====

    @Test
    void countRecentByTargetIgnoresWithdrawnAndOutOfWindow() {
        LocalDateTime inWindow = NOW.minusDays(3);
        LocalDateTime outOfWindow = NOW.minusDays(40);
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason, "
                        + "status, pending_guard, created_at, updated_at) VALUES "
                        + "(71, 100, 'CONTENT_HIDE', 'POST', 999, '理由理由理由理由理由', 'APPROVED', NULL, ?, ?)",
                inWindow, inWindow);
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason, "
                        + "status, pending_guard, created_at, updated_at) VALUES "
                        + "(72, 100, 'CONTENT_HIDE', 'POST', 999, '理由理由理由理由理由', 'REJECTED', NULL, ?, ?)",
                inWindow, inWindow);
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason, "
                        + "status, pending_guard, created_at, updated_at) VALUES "
                        + "(73, 100, 'CONTENT_HIDE', 'POST', 999, '理由理由理由理由理由', 'WITHDRAWN', NULL, ?, ?)",
                inWindow, inWindow);
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason, "
                        + "status, pending_guard, created_at, updated_at) VALUES "
                        + "(74, 100, 'CONTENT_HIDE', 'POST', 999, '理由理由理由理由理由', 'APPROVED', NULL, ?, ?)",
                outOfWindow, outOfWindow);
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason, "
                        + "status, pending_guard, created_at, updated_at) VALUES "
                        + "(75, 100, 'CONTENT_HIDE', 'POST', 999, '理由理由理由理由理由', 'PENDING', 1, ?, ?)",
                inWindow, inWindow);

        int count = appealMapper.countRecentByTarget(100L, "CONTENT_HIDE", "POST", 999L, NOW.minusDays(30));

        // 只算 71（APPROVED）与 72（REJECTED）；73 WITHDRAWN / 74 超窗 / 75 在途都不算
        assertThat(count).isEqualTo(2);
    }

    // ===== ⑧ purgePendingByUser：幂等 =====

    @Test
    void purgePendingByUserIsIdempotentAndKeepsTerminalRows() {
        seed(81L, 100L, "CONTENT_HIDE", "POST", 1L, "PENDING", 1L, NOW);
        seed(82L, 100L, "USER_MUTE", "USER", 100L, "PROCESSING", 1L, NOW);
        seed(83L, 100L, "CONTENT_REJECT", "ANSWER", 2L, "APPROVED", null, NOW);
        seed(84L, 101L, "CONTENT_HIDE", "POST", 3L, "PENDING", 1L, NOW);

        assertThat(appealMapper.purgePendingByUser(100L, "账号注销，申诉自动关闭", NOW)).isEqualTo(2);
        assertThat(statusOf(81L)).isEqualTo("WITHDRAWN");
        assertThat(statusOf(82L)).isEqualTo("WITHDRAWN");
        // 终态行保留（申诉是治理凭证）
        assertThat(statusOf(83L)).isEqualTo("APPROVED");
        // 他人工单不受影响
        assertThat(statusOf(84L)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT pending_guard FROM t_appeal WHERE id = 81", Long.class)).isNull();

        // 幂等：再跑 0 行
        assertThat(appealMapper.purgePendingByUser(100L, "账号注销，申诉自动关闭", NOW)).isZero();
    }

    // ===== ⑨ ModerationLogMapper.findLatestSuccess =====

    @Test
    void findLatestSuccessReturnsNewestSuccessfulMatchingAction() {
        jdbc.update("INSERT INTO t_moderation_log (id, operator_id, action, target_type, target_id, detail, status) "
                + "VALUES (1, 7, 'POST_HIDE', 'POST', 999, '旧的一次隐藏', 'SUCCESS')");
        jdbc.update("INSERT INTO t_moderation_log (id, operator_id, action, target_type, target_id, detail, status) "
                + "VALUES (2, 8, 'POST_HIDE', 'POST', 999, '新的一次隐藏', 'SUCCESS')");
        jdbc.update("INSERT INTO t_moderation_log (id, operator_id, action, target_type, target_id, detail, status) "
                + "VALUES (3, 9, 'POST_HIDE', 'POST', 999, '失败的隐藏', 'FAILED')");
        jdbc.update("INSERT INTO t_moderation_log (id, operator_id, action, target_type, target_id, detail, status) "
                + "VALUES (4, 10, 'POST_DELETE', 'POST', 999, '删除动作不在白名单', 'SUCCESS')");

        ModerationLog latest = moderationLogMapper.findLatestSuccess("POST", 999L, List.of("POST_HIDE"));

        assertThat(latest).isNotNull();
        assertThat(latest.getId()).isEqualTo(2L);
        assertThat(latest.getOperatorId()).isEqualTo(8L);
        assertThat(latest.getDetail()).isEqualTo("新的一次隐藏");

        // 无匹配返回 null
        assertThat(moderationLogMapper.findLatestSuccess("POST", 999L, List.of("QUESTION_HIDE"))).isNull();
    }
}

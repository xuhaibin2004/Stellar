package com.stellarloft.content.map;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V55 用户申诉工单表迁移的 <b>真实脚本</b> 回归（H2 {@code MODE=MySQL}）。
 *
 * <p>直接从 classpath 读取并执行 {@code db/migration-legacy/V55__appeal_system.sql}：迁移脚本的 DDL
 * 本身在 H2 上跑一遍，不维护手抄副本，脚本改动不会被测试漏掉——与
 * {@link AccountDeletionFreezeMigrationTest} 同一模式。{@code AppealMapperTest}
 * （governance-service）里复制粘贴的 {@code CREATE TABLE} 字符串本身容易与脚本漂移，
 * 本测试直接执行脚本原文作为防漂移基线。
 *
 * <p>重点验证 {@code uk_appeal_active_guard (applicant_id, appeal_type, target_type,
 * target_id, pending_guard)} 的并发防重设计：MySQL 8.0 与 H2 {@code MODE=MySQL} 对 UNIQUE KEY
 * 中的 NULL 均视为不冲突，因此终态（{@code pending_guard=NULL}）可以反复插入，
 * 但在途态（{@code pending_guard=1}）重复插入必须撞唯一键。
 */
class V55AppealSystemMigrationTest {

    private static final String V55_SCRIPT = "db/migration-legacy/V55__appeal_system.sql";

    @Test
    void migrationCreatesAppealTableExecutableVerbatim() throws Exception {
        DriverManagerDataSource dataSource = dataSource();

        // 迁移前：表不存在
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThatThrownBy(() -> jdbc.queryForList("SELECT * FROM t_appeal"))
                .isInstanceOf(DataAccessException.class);

        applyMigration(dataSource, V55_SCRIPT);

        // 迁移后：表存在且可插入全部列
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, "
                + "reason, status, pending_guard) VALUES (1, 100, 'USER_BAN', 'USER', 100, "
                + "'这是一条足够长度的申诉理由文字说明', 'PENDING', 1)");
        assertThat(jdbc.queryForObject("SELECT status FROM t_appeal WHERE id = 1", String.class))
                .isEqualTo("PENDING");
        // DEFAULT 'PENDING' 生效：不传 status 时落默认值
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason) "
                + "VALUES (2, 200, 'USER_MUTE', 'USER', 200, '另一条足够长度的申诉理由文字说明')");
        assertThat(jdbc.queryForObject("SELECT status FROM t_appeal WHERE id = 2", String.class))
                .isEqualTo("PENDING");
    }

    @Test
    void uniqueGuardTreatsNullPendingGuardAsNonConflictingButBlocksDuplicateActiveRows() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        applyMigration(dataSource, V55_SCRIPT);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        String insertSql = "INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, "
                + "reason, status, pending_guard) VALUES (?, 300, 'CONTENT_HIDE', 'POST', 777, "
                + "'足够长度的申诉理由文字说明用于测试', ?, ?)";

        // 终态（pending_guard=NULL）可以对同一 applicant/type/target 反复插入
        jdbc.update(insertSql, 10L, "REJECTED", null);
        jdbc.update(insertSql, 11L, "WITHDRAWN", null);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_appeal WHERE applicant_id = 300", Integer.class)).isEqualTo(2);

        // 在途态（pending_guard=1）首次插入成功
        jdbc.update(insertSql, 12L, "PENDING", 1L);

        // 同一 applicant/type/target 再插一条在途态：撞唯一键
        assertThatThrownBy(() -> jdbc.update(insertSql, 13L, "PENDING", 1L))
                .isInstanceOf(DuplicateKeyException.class);
    }

    private static DriverManagerDataSource dataSource() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:appeal-migration-" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    /** 直接执行迁移脚本（剥掉 {@code --} 注释后按分号切分），保证测试与脚本不会漂移 */
    private static void applyMigration(DriverManagerDataSource dataSource, String classpathLocation)
            throws Exception {
        String script = new String(new ClassPathResource(classpathLocation).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        StringBuilder cleaned = new StringBuilder(script.length());
        for (String line : script.split("\n")) {
            if (line.trim().startsWith("--")) {
                continue;
            }
            cleaned.append(line).append('\n');
        }
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            for (String sql : cleaned.toString().split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql);
                }
            }
        }
    }
}

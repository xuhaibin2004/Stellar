package com.stellarloft.content.map;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V54 账号注销冻结迁移的 <b>真实脚本</b> 回归（H2 {@code MODE=MySQL}）。
 *
 * <p>直接从 classpath 读取并执行 {@code db/migration-legacy/V54__account_deletion_freeze.sql}：
 * 迁移脚本的 DDL 本身在 H2 上跑一遍，不维护手抄副本，脚本改动不会被测试漏掉。
 *
 * <p>语义：只新增一个可空列 {@code deletion_frozen_at}，存量行必须保持 NULL
 * （NULL = 从未发起过注销冻结），且不触碰任何既有列。
 */
class AccountDeletionFreezeMigrationTest {

    private static final String V54_SCRIPT = "db/migration-legacy/V54__account_deletion_freeze.sql";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 9, 30);

    @Test
    void migrationAddsNullableDeletionFrozenAtColumnWithoutTouchingExistingRows() throws Exception {
        DriverManagerDataSource dataSource = dataSource();
        createPreV54Schema(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        // 迁移前：列不存在
        assertThatThrownBy(() -> jdbc.queryForList("SELECT deletion_frozen_at FROM t_user"))
                .isInstanceOf(DataAccessException.class);

        applyMigration(dataSource, V54_SCRIPT);

        // 迁移后：列存在，且存量行保持 NULL（不刷默认值、不回填）
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_user WHERE deletion_frozen_at IS NULL", Integer.class))
                .isEqualTo(1);
        // 既有列不受影响
        assertThat(jdbc.queryForObject("SELECT status FROM t_user WHERE id = 1", String.class))
                .isEqualTo("ACTIVE");

        // 新列可写：注销冻结会写入冻结时间
        jdbc.update("UPDATE t_user SET deletion_frozen_at = ? WHERE id = 1", Timestamp.valueOf(NOW));
        assertThat(jdbc.queryForObject("SELECT deletion_frozen_at FROM t_user WHERE id = 1",
                Timestamp.class)).isEqualTo(Timestamp.valueOf(NOW));
    }

    private static DriverManagerDataSource dataSource() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:deletion-freeze-" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    /** V53 之后的 t_user 最小列集（V54 只加一列，其余列不参与本用例） */
    private static void createPreV54Schema(DriverManagerDataSource dataSource) throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                CREATE TABLE t_user (
                    id BIGINT PRIMARY KEY,
                    status VARCHAR(16) NOT NULL,
                    banned_until TIMESTAMP NULL,
                    muted_until TIMESTAMP NULL,
                    punish_reason VARCHAR(255) NULL,
                    updated_at TIMESTAMP NULL,
                    deleted INT NOT NULL DEFAULT 0
                )
                """);
        jdbc.update("INSERT INTO t_user (id, status, deleted) VALUES (1, 'ACTIVE', 0)");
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

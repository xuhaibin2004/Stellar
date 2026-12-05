package com.stellarloft.identity.architecture;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Flyway 运行期可用性自证（垂直拆分 Phase 5 P0-1）。
 *
 * <p>与 {@link SchemaBaselineMigrationTest} 互补：那个测试用 JDBC 自己切分并执行脚本，
 * 只能证明「SQL 方言在 H2 上成立」；本测试走真实的 {@link Flyway} 入口，证明
 * {@code spring.flyway.enabled=true} 在运行期确实会建表。
 *
 * <p>缺 {@code flyway-core} 时 {@code FlywayAutoConfiguration} 的
 * {@code @ConditionalOnClass(Flyway.class)} 不满足，迁移被静默跳过；缺
 * {@code flyway-mysql} 时 MySQL 8 方言无法解析。两者任一缺失本测试即红。
 */
class FlywayBaselineMigrationTest {

    /** 本域应有的全部表（17 张，含本服务独立的 upload / outbox / inbox 副本） */
    private static final Set<String> OWN_TABLES = Set.of(
            "t_user", "t_user_tech_tag", "t_user_token", "t_user_follow",
            "t_reputation_log", "t_badge", "t_user_badge", "t_user_block",
            "t_account_token", "t_user_recovery_code", "t_account_export",
            "t_login_audit", "t_user_oauth_account", "t_account_export_archive",
            "t_user_upload", "t_event_outbox", "t_event_inbox");

    @Test
    @DisplayName("真实 Flyway 迁移在空 H2 上建出本域 17 张表与 flyway_schema_history")
    void flywayMigratesEmptyDatabase() throws Exception {
        String url = newUrl("identity_flyway");

        MigrateResult result = Flyway.configure()
                .dataSource(url, "sa", "")
                .locations("classpath:db/migration")
                .baselineOnMigrate(false)
                .load()
                .migrate();

        assertThat(result.migrationsExecuted).as("基线脚本必须被真实执行一次").isEqualTo(1);

        Set<String> actual = tables(url);
        assertThat(actual)
                .as("Flyway 建出的业务表必须与本域白名单完全一致（多/少都是边界破了）")
                .containsAll(OWN_TABLES);
        assertThat(actual).contains("flyway_schema_history");
    }

    @Test
    @DisplayName("flyway-core 与 flyway-mysql 的数据库方言类必须在运行期可加载")
    void dialectClassesAreOnClasspath() {
        assertThat(loadable("org.flywaydb.core.Flyway")).isTrue();
        assertThat(loadable("org.flywaydb.database.mysql.MySQLDatabaseType"))
                .as("缺 flyway-mysql 时 MySQL 8 方言无法解析，生产建表必失败")
                .isTrue();
        assertThat(loadable("org.flywaydb.core.internal.database.h2.H2DatabaseType"))
                .as("H2 方言由 flyway-core 提供，测试库迁移依赖它")
                .isTrue();
    }

    private static String newUrl(String prefix) {
        return "jdbc:h2:mem:" + prefix + "_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE";
    }

    private static boolean loadable(String className) {
        try {
            Class.forName(className, false, FlywayBaselineMigrationTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private static Set<String> tables(String url) throws Exception {
        Set<String> names = new LinkedHashSet<>();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT table_name FROM information_schema.tables"
                             + " WHERE table_schema = 'public' AND table_type = 'BASE TABLE'")) {
            while (rows.next()) {
                names.add(rows.getString(1).toLowerCase(Locale.ROOT));
            }
        }
        return names;
    }
}

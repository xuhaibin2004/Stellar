package com.stellarloft.identity.architecture;

import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * identity 域基线脚本自证（垂直拆分 Phase 5）。
 *
 * <p>直接用本服务的 {@code classpath:db/migration/V1__init_identity.sql} 在一个空的 H2
 * 内存库里建全套表——这是「拆库真的拆干净了」的最强证据：脚本里但凡漏一张表、混进一张
 * 别人的表，或者写了 H2 不认的方言，这里就会红。
 */
class SchemaBaselineMigrationTest {

    /** 本域基线脚本（Flyway 版本化迁移的唯一入口） */
    private static final String BASELINE_SCRIPT = "db/migration/V1__init_identity.sql";

    /** 本域应有的全部表（17 张，含本服务独立的 upload / outbox / inbox 副本） */
    private static final Set<String> OWN_TABLES = Set.of(
            "t_user", "t_user_tech_tag", "t_user_token", "t_user_follow",
            "t_reputation_log", "t_badge", "t_user_badge", "t_user_block",
            "t_account_token", "t_user_recovery_code", "t_account_export",
            "t_login_audit", "t_user_oauth_account", "t_account_export_archive",
            "t_user_upload", "t_event_outbox", "t_event_inbox");

    @Test
    @DisplayName("identity 基线脚本可在 H2 独立建库，且只建本域 17 张表")
    void baselineCreatesOnlyIdentityTables() throws Exception {
        DataSource dataSource = newH2("identity_baseline");

        executeScript(dataSource, BASELINE_SCRIPT);
        Set<String> actual = tables(dataSource);

        assertThat(actual)
                .as("基线脚本建出的表必须与本域白名单完全一致（多/少都是边界破了）")
                .containsExactlyInAnyOrderElementsOf(OWN_TABLES);
    }

    @Test
    @DisplayName("种子数据：8 枚系统徽章且 is_system=1，其余表不预置业务数据")
    void baselineSeedsOnlyBadges() throws Exception {
        DataSource dataSource = newH2("identity_seed");

        executeScript(dataSource, BASELINE_SCRIPT);

        assertThat(count(dataSource, "t_badge")).isEqualTo(8);
        assertThat(count(dataSource, "t_badge WHERE is_system = 1")).isEqualTo(8);
        assertThat(count(dataSource, "t_user")).isZero();
    }

    private static DataSource newH2(String prefix) {
        return new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:" + prefix + "_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE", "sa", "");
    }

    private static void executeScript(DataSource dataSource, String classpathScript) throws Exception {
        String script = new String(new ClassPathResource(classpathScript).getInputStream().readAllBytes(),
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

    private static Set<String> tables(DataSource dataSource) throws Exception {
        Set<String> names = new LinkedHashSet<>();
        try (Connection connection = dataSource.getConnection();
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

    private static int count(DataSource dataSource, String from) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + from)) {
            rows.next();
            return rows.getInt(1);
        }
    }
}

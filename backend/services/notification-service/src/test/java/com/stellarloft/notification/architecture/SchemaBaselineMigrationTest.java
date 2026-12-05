package com.stellarloft.notification.architecture;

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
 * notification 域基线脚本自证（垂直拆分 Phase 5）。
 *
 * <p>通知域只要「8 张业务表 + inbox」：站内通知、摘要、偏好、私信。它只消费事件、
 * 从不发事件，所以没有 outbox——这一点必须在基线里体现出来。
 */
class SchemaBaselineMigrationTest {

    /** 本域基线脚本（Flyway 版本化迁移的唯一入口） */
    private static final String BASELINE_SCRIPT = "db/migration/V1__init_notification.sql";

    /** 本域应有的全部表（9 张 = 8 业务 + inbox，无 outbox） */
    private static final Set<String> OWN_TABLES = Set.of(
            "t_notification", "t_conversation", "t_message",
            "t_notification_preference", "t_notification_digest_setting",
            "t_notification_digest", "t_notification_digest_item",
            "t_notification_digest_schedule", "t_event_inbox");

    /** 其他域的表：出现任意一张都说明脚本没切干净 */
    private static final Set<String> FOREIGN_TABLES = Set.of(
            "t_user", "t_user_token", "t_login_audit", "t_user_upload",
            "t_post", "t_question", "t_answer", "t_board",
            "t_report", "t_appeal", "t_email_outbox");

    @Test
    @DisplayName("notification 基线脚本可在 H2 独立建库，且只建本域 9 张表")
    void baselineCreatesOnlyNotificationTables() throws Exception {
        DataSource dataSource = newH2("notification_baseline");

        executeScript(dataSource, BASELINE_SCRIPT);
        Set<String> actual = tables(dataSource);

        assertThat(actual)
                .as("基线脚本建出的表必须与本域白名单完全一致（多/少都是边界破了）")
                .containsExactlyInAnyOrderElementsOf(OWN_TABLES);
        assertThat(actual)
                .as("纯消费域不该有 outbox 表（有 outbox 说明还留着生产事件的能力）")
                .doesNotContain("t_event_outbox");
        assertThat(actual)
                .as("基线脚本里混进了别的域的表")
                .doesNotContainAnyElementsOf(FOREIGN_TABLES);
    }

    @Test
    @DisplayName("种子数据：摘要调度单行，通知/私信表不预置")
    void baselineSeedsOnlyDigestSchedule() throws Exception {
        DataSource dataSource = newH2("notification_seed");

        executeScript(dataSource, BASELINE_SCRIPT);

        assertThat(count(dataSource, "t_notification_digest_schedule")).isEqualTo(1);
        assertThat(count(dataSource, "t_notification")).isZero();
        assertThat(count(dataSource, "t_message")).isZero();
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

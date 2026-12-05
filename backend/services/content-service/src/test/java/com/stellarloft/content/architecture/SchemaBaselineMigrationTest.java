package com.stellarloft.content.architecture;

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
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * content 域基线脚本自证（垂直拆分 Phase 5）。
 *
 * <p>直接用本服务的 {@code classpath:db/migration/V1__init_content.sql} 在一个空的 H2
 * 内存库里建全套表——这是「拆库真的拆干净了」的最强证据：脚本里但凡漏一张表、混进一张
 * 别人的表，或者写了 H2 不认的方言，这里就会红。
 *
 * <p>断言三条：
 * <ol>
 *   <li>脚本能在 H2（{@code MODE=MySQL}）下完整执行；</li>
 *   <li>建出来的表集合与本域白名单<b>完全相等</b>（多一张少一张都失败）；</li>
 *   <li>其他四个域的表一张都不许出现。</li>
 * </ol>
 */
class SchemaBaselineMigrationTest {

    /** 本域基线脚本（Flyway 版本化迁移的唯一入口） */
    private static final String BASELINE_SCRIPT = "db/migration/V1__init_content.sql";

    /** 本域应有的全部表（26 张，含本服务独立的 upload / outbox / inbox 副本） */
    private static final Set<String> OWN_TABLES = Set.of(
            "t_board", "t_post", "t_question", "t_answer",
            "t_comment", "t_answer_comment", "t_question_comment",
            "t_post_tag", "t_question_tag", "t_tag", "t_tag_alias", "t_tag_follow",
            "t_post_like", "t_post_favorite",
            "t_answer_vote", "t_comment_vote", "t_question_comment_vote", "t_answer_comment_vote",
            "t_post_view_daily", "t_question_view_daily", "t_view_flush_receipt",
            "t_content_daily_quota", "t_content_user_projection",
            "t_user_upload", "t_event_outbox", "t_event_inbox");

    /** 其他域的表：出现任意一张都说明脚本没切干净 */
    private static final List<String> FOREIGN_TABLES = List.of(
            "t_user", "t_user_token", "t_user_follow", "t_user_block", "t_user_badge",
            "t_reputation_log", "t_login_audit", "t_badge",
            "t_account_token", "t_account_export", "t_account_export_archive",
            "t_report", "t_moderation_log", "t_announcement", "t_announcement_read",
            "t_sensitive_word", "t_sensitive_word_meta", "t_appeal",
            "t_notification", "t_notification_preference", "t_notification_digest",
            "t_notification_digest_item", "t_notification_digest_setting",
            "t_notification_digest_schedule", "t_conversation", "t_message",
            "t_email_outbox", "t_email_preference", "t_email_unsubscribe_token", "t_email_suppression");

    @Test
    @DisplayName("content 基线脚本可在 H2 独立建库，且只建本域 26 张表")
    void baselineCreatesOnlyContentTables() throws Exception {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:content_baseline_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE", "sa", "");

        executeScript(dataSource, BASELINE_SCRIPT);
        Set<String> actual = tables(dataSource);

        assertThat(actual)
                .as("基线脚本建出的表必须与本域白名单完全一致（多/少都是边界破了）")
                .containsExactlyInAnyOrderElementsOf(OWN_TABLES);
        assertThat(actual)
                .as("基线脚本里混进了别的域的表")
                .doesNotContainAnyElementsOf(FOREIGN_TABLES);
    }

    @Test
    @DisplayName("种子数据：板块 5 条，配额表不预置（回填脚本负责）")
    void baselineSeedsOnlyBoardData() throws Exception {
        DataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:content_seed_" + UUID.randomUUID()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE", "sa", "");

        executeScript(dataSource, BASELINE_SCRIPT);

        assertThat(count(dataSource, "t_board")).isEqualTo(5);
        assertThat(count(dataSource, "t_content_daily_quota")).isZero();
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
                names.add(rows.getString(1).toLowerCase(java.util.Locale.ROOT));
            }
        }
        return names;
    }

    private static int count(DataSource dataSource, String table) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rows.next();
            return rows.getInt(1);
        }
    }
}

package com.stellarloft.content.map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V53 动态敏感词词库迁移的 <b>真实 SQL</b> 回归（H2 {@code MODE=MySQL}）。
 *
 * <p>与 V52 的迁移测试同口径：<b>直接从 classpath 读取并执行
 * {@code db/migration-legacy/V53__dynamic_sensitive_words.sql}</b>，不维护手抄副本，
 * 因此脚本改动不会被测试漏掉。仅有两处测试口径替换，均在代码里就近注明。
 *
 * <p>覆盖 H2 与 MySQL 语义必须一致的四件事：默认值、归一化列的唯一键（大小写/全半角变体互斥）、
 * 物理删除后可重录、以及「索引级 COMMENT 会触发 H2 42001」这条迁移纪律。
 */
class SensitiveWordMigrationTest {

    private static final String V53_SCRIPT = "db/migration-legacy/V53__dynamic_sensitive_words.sql";

    /** 测试口径：MySQL 的 utf8mb4_0900_ai_ci 在 H2 用 VARCHAR_IGNORECASE 模拟 */
    private static final String MYSQL_NORMALIZED_COLUMN = "normalized_word VARCHAR(64)";
    private static final String H2_NORMALIZED_COLUMN = "normalized_word VARCHAR_IGNORECASE(64)";

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        Class.forName("org.h2.Driver");
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:sensitive-word-" + System.nanoTime()
                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        applyMigration();
    }

    @AfterEach
    void tearDown() throws SQLException {
        if (connection != null) {
            connection.close();
        }
    }

    // ===== 迁移本身 =====

    @Test
    @DisplayName("迁移建出两张表，并预置 meta 单行 (1, 1)")
    void migrationCreatesBothTablesAndSeedsVersionRow() throws SQLException {
        assertThat(countRows("t_sensitive_word")).isZero();
        assertThat(countRows("t_sensitive_word_meta")).isEqualTo(1);

        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT id, version FROM t_sensitive_word_meta")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt("id")).isEqualTo(1);
            assertThat(rs.getLong("version")).isEqualTo(1L);
        }
    }

    @Test
    @DisplayName("词条列默认值：is_active=1 / category=OTHER / match_mode=CONTAINS / source=MANUAL")
    void columnDefaultsMatchTheContract() throws SQLException {
        insertWord(1L, "Free", "free");

        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT is_active, category, match_mode, source, remark, created_at, updated_at"
                             + " FROM t_sensitive_word WHERE id = 1")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt("is_active")).isEqualTo(1);
            assertThat(rs.getString("category")).isEqualTo("OTHER");
            assertThat(rs.getString("match_mode")).isEqualTo("CONTAINS");
            assertThat(rs.getString("source")).isEqualTo("MANUAL");
            assertThat(rs.getString("remark")).isNull();
            assertThat(rs.getTimestamp("created_at")).isNotNull();
            assertThat(rs.getTimestamp("updated_at")).isNotNull();
        }
    }

    @Test
    @DisplayName("归一化列唯一键：free 与 FREE / ＦＲＥＥ 互斥（大小写 + 全半角变体不能重复入库）")
    void normalizedColumnRejectsCaseAndWidthVariants() throws SQLException {
        insertWord(1L, "Free", "free");

        // 模拟治理侧归一化后写入：ＦＲＥＥ 归一化也是 free
        assertThatThrownBy(() -> insertWord(2L, "FREE", "FREE"))
                .isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> insertWord(3L, "ＦＲＥＥ", "free"))
                .isInstanceOf(SQLException.class);
        assertThat(countRows("t_sensitive_word")).isEqualTo(1);
    }

    @Test
    @DisplayName("物理删除后同名词可重新录入（唯一键被释放，这正是「删除」与「停用」的分工）")
    void physicalDeleteReleasesTheUniqueKey() throws SQLException {
        insertWord(1L, "Free", "free");
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM t_sensitive_word WHERE id = ?")) {
            ps.setLong(1, 1L);
            assertThat(ps.executeUpdate()).isEqualTo(1);
        }
        // 停用只改标志位，唯一键仍然占着；删除才允许重新录入
        insertWord(2L, "Free", "free");
        assertThat(countRows("t_sensitive_word")).isEqualTo(1);
    }

    @Test
    @DisplayName("停用保留：is_active=0 的行仍占唯一键（重复录入必须被拒）")
    void deactivatedRowStillOwnsTheUniqueKey() throws SQLException {
        insertWord(1L, "Free", "free");
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE t_sensitive_word SET is_active = 0 WHERE id = 1");
        }
        assertThatThrownBy(() -> insertWord(2L, "Free", "free")).isInstanceOf(SQLException.class);
        assertThat(countRows("t_sensitive_word")).isEqualTo(1);
    }

    @Test
    @DisplayName("词条列宽 64：65 个字符被数据库拒绝（应用层校验是第二道防线）")
    void wordColumnRejectsOverlongInput() {
        String tooLong = "a".repeat(65);
        assertThatThrownBy(() -> insertWord(1L, tooLong, tooLong)).isInstanceOf(SQLException.class);
    }

    @Test
    @DisplayName("版本号单调：version = version + 1 在单行表上可重复执行")
    void versionRowSupportsMonotonicIncrement() throws SQLException {
        try (Statement statement = connection.createStatement()) {
            assertThat(statement.executeUpdate(
                    "UPDATE t_sensitive_word_meta SET version = version + 1 WHERE id = 1")).isEqualTo(1);
            assertThat(statement.executeUpdate(
                    "UPDATE t_sensitive_word_meta SET version = version + 1 WHERE id = 1")).isEqualTo(1);
            // 「单行」是应用层约定（固定写 id = 1），数据库只保证主键唯一：
            // 重复插入 id=1 必须被拒，否则两行版本号会让「当前版本」变成随机值
            assertThatThrownBy(() -> statement.executeUpdate(
                    "INSERT INTO t_sensitive_word_meta (id, version) VALUES (1, 1)"))
                    .isInstanceOf(SQLException.class);
        }
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT version FROM t_sensitive_word_meta WHERE id = 1")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getLong(1)).isEqualTo(3L);
        }
    }

    @Test
    @DisplayName("三个索引就位：唯一键 + (is_active,id) + (category,is_active,id)")
    void indexesAreCreated() throws SQLException {
        List<String> indexes = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT index_name FROM information_schema.indexes WHERE table_name = ?")) {
            ps.setString(1, "t_sensitive_word");
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    indexes.add(rs.getString(1).toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        // H2 会把 UNIQUE KEY 的索引命名为 uk_sensitive_word_norm_INDEX_n，只能按前缀匹配
        assertThat(indexes).anyMatch(name -> name.startsWith("uk_sensitive_word_norm"));
        assertThat(indexes).contains("idx_sensitive_word_active_id", "idx_sensitive_word_cat_active");
    }

    @Test
    @DisplayName("迁移纪律：索引定义不得写索引级 COMMENT（H2 2.3.x 会报 42001）")
    void indexDefinitionsCarryNoComment() throws Exception {
        String script = readScript();
        for (String line : script.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("KEY ") && !trimmed.startsWith("UNIQUE KEY ")) {
                continue;
            }
            assertThat(trimmed).as("索引级 COMMENT 会让 H2 建表失败: %s", trimmed)
                    .doesNotContainIgnoringCase("COMMENT");
        }
    }

    // ===== 夹具 =====

    private void insertWord(long id, String word, String normalizedWord) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO t_sensitive_word (id, word, normalized_word, created_by, updated_by)"
                        + " VALUES (?, ?, ?, 9, 9)")) {
            ps.setLong(1, id);
            ps.setString(2, word);
            ps.setString(3, normalizedWord);
            ps.executeUpdate();
        }
    }

    private int countRows(String table) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static String readScript() throws Exception {
        return new String(new ClassPathResource(V53_SCRIPT).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
    }

    /**
     * 直接执行迁移脚本（剥掉 {@code --} 注释后按分号切分），保证测试与脚本不会漂移。
     *
     * <p>唯一的口径替换：MySQL 的 {@code utf8mb4_0900_ai_ci} 不区分大小写，
     * H2 用 {@code VARCHAR_IGNORECASE} 模拟；否则「大小写变体撞唯一键」这条用例在 H2 上
     * 永远为绿（H2 默认大小写敏感），等于没测。
     */
    private void applyMigration() throws Exception {
        String script = readScript();
        StringBuilder cleaned = new StringBuilder(script.length());
        for (String line : script.split("\n")) {
            if (line.trim().startsWith("--")) {
                continue;
            }
            cleaned.append(line).append('\n');
        }
        String adapted = cleaned.toString()
                .replace(MYSQL_NORMALIZED_COLUMN, H2_NORMALIZED_COLUMN);
        assertThat(adapted).as("迁移脚本的 normalized_word 列定义变了，测试口径替换需要同步")
                .contains(H2_NORMALIZED_COLUMN);

        try (Statement statement = connection.createStatement()) {
            for (String sql : adapted.split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql);
                }
            }
        }
    }
}

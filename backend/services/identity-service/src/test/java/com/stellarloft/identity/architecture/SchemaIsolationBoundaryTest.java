package com.stellarloft.identity.architecture;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 身份域库边界门禁（垂直拆分 Phase 6）。
 *
 * <p>把本服务<b>全部生产代码</b>里的 SQL 字面量与 {@code @TableName} 捞出来，逐个核对表名是否属于本域。
 * 拆库之后「读了别人的表」不再是性能问题，而是 {@code Table 'stellar_x.t_answer' doesn't exist} 的线上 500。
 *
 * <p>身份域历史上最容易顺手 JOIN 内容域（采纳榜直查 {@code t_answer}）。拆库后这条路径必须走
 * {@code t_user.accepted_answer_count} + Outbox 增量同步。
 *
 * <p><b>扫描器为什么这么写</b>（P2-5）：
 * <ul>
 *   <li>关键字不能带硬编码空格（旧版 {@code " from "} 匹配不到文本块里的换行），改 {@code \b} 词边界；</li>
 *   <li>多段字符串拼接必须合并后再判断，否则第二段没有关键字被漏掉；</li>
 *   <li>文本块内部可以有任意引号，普通字面量正则在那里会错位——先用等长空白遮蔽再扫；</li>
 *   <li>还要覆盖 {@code src/main/resources}（SQL / YAML）与 {@code common-web}（5 个服务共享，
 *       历史上 OutboxMetrics 就漏在这里）。</li>
 * </ul>
 */
class SchemaIsolationBoundaryTest {

    /** 本域基线脚本：表清单的唯一真相 */
    private static final String BASELINE_SCRIPT = "db/migration/V1__init_identity.sql";

    /** 本域允许出现的全部表（与基线脚本逐字对齐，17 张） */
    private static final Set<String> OWN_TABLES = Set.of(
            "t_user", "t_user_tech_tag", "t_user_token", "t_user_follow", "t_reputation_log", "t_badge",
            "t_user_badge", "t_user_block", "t_account_token", "t_user_recovery_code", "t_account_export",
            "t_login_audit", "t_user_oauth_account", "t_account_export_archive", "t_user_upload",
            "t_event_outbox", "t_event_inbox");

    /** common-web 是共享库，只允许碰 outbox / inbox（每个服务在自己的 schema 里各有一份副本） */
    private static final Set<String> COMMON_WEB_TABLES = Set.of("t_event_outbox", "t_event_inbox");

    /**
     * 拆分过程中真实出现过跨域访问的表。
     *
     * <p>单独列出来是为了在回归时给出「你又把身份域写成共库了」这种一眼能懂的失败信息。
     */
    private static final List<String> FORMERLY_CROSS_DOMAIN = List.of(
            "t_post", "t_question", "t_answer", "t_comment", "t_report", "t_email_outbox", "t_notification",
            "t_conversation");

    private static final Pattern TABLE_NAME = Pattern.compile("\\bt_[a-z0-9_]+\\b");

    /** 文本块：内部可含任意引号与换行 */
    private static final Pattern TEXT_BLOCK = Pattern.compile("\"\"\"\\R?([\\s\\S]*?)\"\"\"");

    /** 普通字符串字面量（单行、处理转义）；字符类内不能用 \R，显式写 \r\n */
    private static final Pattern STRING_LITERAL = Pattern.compile("\"((?:[^\"\\\\\\r\\n]|\\\\.)*)\"");

    /** SQL 片段判定：出现任一关键字或表名即视为 SQL，相邻片段会被合并成一条语句 */
    private static final Pattern SQL_FRAGMENT = Pattern.compile(
            "\\b(select|insert|update|delete|from|join|into|where|values|set)\\b");

    @Test
    @DisplayName("生产代码里出现的每一张表都属于身份域（17 张白名单）")
    void everyReferencedTableBelongsToThisDomain() {
        Set<String> referenced = referencedTables();

        assertThat(referenced)
                .as("扫描结果为空说明 SQL 字面量提取失效，这个测试会变成空转——先修扫描器再谈边界")
                .isNotEmpty();
        assertThat(referenced)
                .as("身份域生产代码引用了别的库的表，拆库后会直接 500")
                .allMatch(OWN_TABLES::contains);
    }

    @Test
    @DisplayName("历史上跨域读过的那批表一张都不许回来")
    void noFormerlyCrossDomainTableComesBack() {
        Set<String> referenced = referencedTables();

        for (String table : FORMERLY_CROSS_DOMAIN) {
            assertThat(referenced)
                    .as("%s 属于别的域，身份域不能再直接读它（应改走内部 RPC 或本域计数列）", table)
                    .doesNotContain(table);
        }
    }

    @Test
    @DisplayName("resources 里的 SQL / YAML 也只能出现本域表")
    void resourcesReferenceOnlyOwnTables() {
        Set<String> referenced = new TreeSet<>();
        for (Path file : resourceFiles(Path.of("src/main/resources"))) {
            collectFromText(read(file), referenced);
        }

        assertThat(referenced)
                .as("resources 里出现了别的库的表（归档的 migration-legacy 已排除）")
                .allMatch(OWN_TABLES::contains);
    }

    @Test
    @DisplayName("common-web 只碰 outbox / inbox，不许硬编码任何域表")
    void commonWebTouchesOnlyOutboxTables() {
        Set<String> referenced = new TreeSet<>();
        for (Path file : javaSources(resolveCommonWebSources())) {
            collectFromSource(read(file), referenced);
        }

        assertThat(referenced)
                .as("common-web 被 5 个服务共享，出现域表名意味着某个服务会跨库直查")
                .isSubsetOf(COMMON_WEB_TABLES);
    }

    @Test
    @DisplayName("代码白名单与基线脚本的表清单完全一致（两处漂移会互相打脸）")
    void codeWhitelistMatchesBaselineScript() throws IOException {
        Set<String> declaredInScript = tablesDeclaredIn(BASELINE_SCRIPT);

        assertThat(declaredInScript)
                .as("基线脚本解析为空，说明文件不在 classpath 或格式变了")
                .isNotEmpty();
        assertThat(OWN_TABLES)
                .as("白名单与 %s 不一致：新增表必须同时改脚本和这个常量", BASELINE_SCRIPT)
                .containsExactlyInAnyOrderElementsOf(declaredInScript);
    }

    // ===== 扫描器 =====

    private static Set<String> referencedTables() {
        Set<String> tables = new TreeSet<>();
        for (Path file : javaSources(Path.of("src/main/java"))) {
            collectFromSource(read(file), tables);
        }
        for (Path file : resourceFiles(Path.of("src/main/resources"))) {
            collectFromText(read(file), tables);
        }
        return tables;
    }

    private static void collectFromSource(String source, Set<String> sink) {
        for (String statement : sqlStatements(source)) {
            Matcher table = TABLE_NAME.matcher(statement);
            while (table.find()) {
                sink.add(table.group());
            }
        }
    }

    private static void collectFromText(String text, Set<String> sink) {
        Matcher table = TABLE_NAME.matcher(text.toLowerCase(Locale.ROOT));
        while (table.find()) {
            sink.add(table.group());
        }
    }

    /**
     * 把源码里的字面量按出现顺序聚成「语句」。
     *
     * <p>只有两种字面量算 SQL：<b>整串就是表名</b>（{@code @TableName("t_user_upload")}）
     * 或<b>含 SQL 关键字</b>。相邻的 SQL 片段会合并，覆盖多段拼接
     * （{@code "SELECT ..." + " FROM t_x"}）。
     *
     * <p>刻意不把「仅含表名」的文案当 SQL：文档字符串里的表名会让门禁产生假阳性，
     * 最后只能靠加白名单绕过，反而失去意义。
     */
    private static List<String> sqlStatements(String source) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String literal : stringLiterals(source)) {
            String value = literal.toLowerCase(Locale.ROOT);
            boolean sqlLike = TABLE_NAME.matcher(value).matches()
                    || SQL_FRAGMENT.matcher(value).find();
            if (sqlLike) {
                current.append(' ').append(value);
            } else if (current.length() > 0) {
                statements.add(current.toString());
                current.setLength(0);
            }
        }
        if (current.length() > 0) {
            statements.add(current.toString());
        }
        return statements;
    }

    /** 按出现位置提取全部字符串字面量（含文本块）；文本块先用等长空白遮蔽再扫普通字面量 */
    private static List<String> stringLiterals(String source) {
        List<Literal> found = new ArrayList<>();
        StringBuilder masked = new StringBuilder(source);
        Matcher block = TEXT_BLOCK.matcher(source);
        while (block.find()) {
            found.add(new Literal(block.start(), block.group(1)));
            for (int i = block.start(); i < block.end(); i++) {
                masked.setCharAt(i, ' ');
            }
        }
        Matcher literal = STRING_LITERAL.matcher(masked);
        while (literal.find()) {
            found.add(new Literal(literal.start(), literal.group(1)));
        }
        found.sort(Comparator.comparingInt(Literal::start));
        return found.stream().map(Literal::value).toList();
    }

    private record Literal(int start, String value) {
    }

    private static List<Path> javaSources(Path root) {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(path -> path.toString().endsWith(".java")).toList();
        } catch (IOException e) {
            throw new IllegalStateException("扫描源码失败: " + root, e);
        }
    }

    private static List<Path> resourceFiles(Path root) {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(SchemaIsolationBoundaryTest::isScannableResource).toList();
        } catch (IOException e) {
            throw new IllegalStateException("扫描资源失败: " + root, e);
        }
    }

    private static boolean isScannableResource(Path path) {
        String normalized = path.toString().replace('\\', '/');
        if (normalized.contains("db/migration-legacy")) {
            return false;
        }
        // 只扫 SQL：YAML 里的表名通常只出现在注释里（说明「本服务没有这张表」），
        // 拿它当跨库证据会制造假阳性
        return normalized.endsWith(".sql");
    }

    /** 从模块目录向上找 common/common-web 源码根（surefire 的 user.dir 是模块目录） */
    private static Path resolveCommonWebSources() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 6 && dir != null; depth++, dir = dir.getParent()) {
            Path candidate = dir.resolve("common/common-web/src/main/java");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("找不到 common/common-web 源码目录（user.dir="
                + System.getProperty("user.dir") + "）");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取失败: " + file, e);
        }
    }

    private static Set<String> tablesDeclaredIn(String classpathScript) throws IOException {
        String script = new String(new ClassPathResource(classpathScript).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        Set<String> tables = new TreeSet<>();
        Matcher matcher = Pattern.compile("CREATE TABLE (t_[a-z0-9_]+)").matcher(script);
        while (matcher.find()) {
            tables.add(matcher.group(1));
        }
        return tables;
    }
}

package com.stellarloft.mail.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 邮件域表边界门禁：{@code mail-service} 对 {@code t_user} <b>零 SQL 引用</b>。
 *
 * <p>历史背景：过渡期共库时 {@code MailUserDirectoryMapper} 直接 SELECT {@code t_user}；
 * 物理拆库后 mail 库没有这张表。用户目录已改走 identity 的内部接口
 * {@code GET /internal/users/{userId}/mail-profile}，本测试负责防止回退。
 *
 * <p>扫描口径只匹配 SQL 上下文（{@code FROM/JOIN/INTO/UPDATE/TABLE t_user}），
 * 不误伤解释「为什么不再查 t_user」的注释。
 */
class MailUserDirectoryMapperBoundaryTest {

    /** SQL 里引用 t_user 的形态；注释里出现 t_user 不算违规 */
    private static final Pattern SQL_REFERENCE = Pattern.compile(
            "(?i)\\b(?:from|join|into|update|table|delete\\s+from)\\s+`?t_user`?\\b");

    @Test
    void mailSourcesNeverQueryUserTable() throws IOException {
        Path src = Path.of("src/main/java");
        assertThat(src).as("必须在 mail-service 模块根目录运行测试").exists();

        List<String> violations = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(src)) {
            for (Path file : stream.filter(p -> p.toString().endsWith(".java")).toList()) {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                if (SQL_REFERENCE.matcher(content).find()) {
                    violations.add(src.relativize(file).toString());
                }
            }
        }
        assertThat(violations)
                .as("mail 库不含 t_user：用户目录必须走 identity 内部接口，禁止回退为跨库直查")
                .isEmpty();
    }

    @Test
    void historicalDirectoryMapperIsGone() {
        assertThat(Files.exists(Path.of(
                "src/main/java/com/stellarloft/mail/map/MailUserDirectoryMapper.java")))
                .as("过渡期 Mapper 必须彻底删除，避免有人重新注入")
                .isFalse();
    }
}

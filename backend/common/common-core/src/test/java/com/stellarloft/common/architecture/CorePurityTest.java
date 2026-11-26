package com.stellarloft.common.architecture;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * common-core 边界门禁：核心工具/常量必须保持零框架依赖，否则 common-api、Feign 客户端
 * 和网关都会被 Maven 传递依赖污染。
 */
class CorePurityTest {

    private static final Path MAIN_JAVA = Path.of("src/main/java");

    /** 只要出现即视为违规的框架/容器前缀 */
    private static final List<String> FORBIDDEN_IMPORT_PREFIXES = List.of(
            "org.springframework.", "com.baomidou.", "org.mybatis.", "org.apache.ibatis.",
            "jakarta.", "javax.servlet.", "io.swagger.", "com.fasterxml.", "lombok.");

    private static final Pattern IMPORT_PATTERN = Pattern.compile(
            "^\\s*import\\s+(?:static\\s+)?([\\w.]+)\\s*;", Pattern.MULTILINE);

    private static final Pattern FRAMEWORK_ANNOTATION = Pattern.compile(
            "^\\s*@(Component|Configuration|Service|Repository|RestController|Controller|Mapper|Entity|TableName|ConfigurationProperties)\\b",
            Pattern.MULTILINE);

    @Test
    @DisplayName("common-core 主源码不得 import 任何框架类型")
    void coreHasNoFrameworkImports() throws IOException {
        List<Path> files = javaFilesUnderMain();
        assertThat(files)
                .as("扫描根 %s 至少要扫到 5 个源文件，防止路径写错后空转通过", MAIN_JAVA)
                .hasSizeGreaterThanOrEqualTo(5);

        List<String> violations = new ArrayList<>();
        for (Path file : files) {
            String source = Files.readString(file);
            Matcher imports = IMPORT_PATTERN.matcher(source);
            while (imports.find()) {
                String target = imports.group(1);
                if (FORBIDDEN_IMPORT_PREFIXES.stream().anyMatch(target::startsWith)) {
                    violations.add(file.getFileName() + " -> " + target);
                }
            }
            if (FRAMEWORK_ANNOTATION.matcher(source).find()) {
                violations.add(file.getFileName() + " -> 出现框架注解");
            }
        }
        assertThat(violations).as("common-core 只允许 JDK 依赖").isEmpty();
    }

    private static List<Path> javaFilesUnderMain() throws IOException {
        if (!Files.isDirectory(MAIN_JAVA)) {
            throw new IllegalStateException("common-core 缺少 src/main/java: " + MAIN_JAVA.toAbsolutePath());
        }
        try (Stream<Path> walk = Files.walk(MAIN_JAVA)) {
            return walk.filter(path -> path.toString().endsWith(".java")).toList();
        }
    }
}

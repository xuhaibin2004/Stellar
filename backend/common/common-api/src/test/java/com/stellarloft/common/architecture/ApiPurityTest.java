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
 * common-api 边界门禁：契约模块只描述形状（DTO / 错误码 / 业务异常 / SPI），
 * 不允许出现 Spring、MyBatis、Servlet、Swagger 等实现技术栈，也不允许实现注解。
 */
class ApiPurityTest {

    private static final Path MAIN_JAVA = Path.of("src/main/java");

    private static final List<String> FORBIDDEN_IMPORT_PREFIXES = List.of(
            "org.springframework.", "com.baomidou.", "org.mybatis.", "org.apache.ibatis.",
            "jakarta.", "javax.servlet.", "io.swagger.", "com.fasterxml.", "lombok.");

    private static final Pattern IMPORT_PATTERN = Pattern.compile(
            "^\\s*import\\s+(?:static\\s+)?([\\w.]+)\\s*;", Pattern.MULTILINE);

    private static final Pattern IMPLEMENTATION_ANNOTATION = Pattern.compile(
            "^\\s*@(Component|Configuration|Service|Repository|RestController|Controller|Mapper|Entity|TableName|ConfigurationProperties)\\b",
            Pattern.MULTILINE);

    @Test
    @DisplayName("common-api 主源码不得 import 框架类型或声明实现注解")
    void apiStaysFrameworkFree() throws IOException {
        List<Path> files = javaFilesUnderMain();
        assertThat(files)
                .as("扫描根 %s 至少要扫到 8 个契约文件，防止路径写错后空转通过", MAIN_JAVA)
                .hasSizeGreaterThanOrEqualTo(8);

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
            if (IMPLEMENTATION_ANNOTATION.matcher(source).find()) {
                violations.add(file.getFileName() + " -> 出现实现/持久化注解");
            }
        }
        assertThat(violations).as("common-api 只允许 JDK 依赖").isEmpty();
    }

    private static List<Path> javaFilesUnderMain() throws IOException {
        if (!Files.isDirectory(MAIN_JAVA)) {
            throw new IllegalStateException("common-api 缺少 src/main/java: " + MAIN_JAVA.toAbsolutePath());
        }
        try (Stream<Path> walk = Files.walk(MAIN_JAVA)) {
            return walk.filter(path -> path.toString().endsWith(".java")).toList();
        }
    }
}

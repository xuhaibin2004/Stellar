package com.stellarloft.content.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 安全规则的<b>声明顺序</b>回归（V52）。
 *
 * <p>Spring Security 的 {@code authorizeHttpRequests} 是<b>首个匹配生效</b>：{@code GET /api/tags/following}
 * 如果被声明在 {@code GET /api/tags/**} 的 {@code permitAll} 之后，就会被当成公开接口放行，
 * Controller 里的 {@code currentUser} 变成 {@code null}——结果是 500 或者「永远是空列表」。
 *
 * <p>这类顺序问题编译期发现不了、单元测试也覆盖不到（要拉起整条过滤链），所以这里直接读源码断言顺序，
 * 与仓库里既有做法一致（{@code SearchMapper} 的 SQL 文本断言、{@code ArchitectureGateTest} 的源码扫描）。
 */
class SecurityRuleOrderTest {

    private static final Path SECURITY_CONFIG =
            Path.of("src/main/java/com/stellarloft/content/config/SecurityConfig.java");

    private static final String FOLLOWING_MATCHER = "\"/api/tags/following\"";
    private static final String TAGS_WILDCARD_MATCHER = "\"/api/tags/**\"";

    @Test
    void tagFollowingIsDeclaredBeforeTheTagsWildcard() throws IOException {
        String source = Files.readString(SECURITY_CONFIG);

        int following = source.indexOf(FOLLOWING_MATCHER);
        int wildcard = source.indexOf(TAGS_WILDCARD_MATCHER);

        assertThat(following).as("必须为 GET /api/tags/following 声明登录规则").isGreaterThanOrEqualTo(0);
        assertThat(wildcard).as("GET /api/tags/** 的通配放行规则必须仍然存在").isGreaterThanOrEqualTo(0);
        assertThat(following)
                .as("字面量规则必须声明在 /api/tags/** 通配之前（首个匹配生效）")
                .isLessThan(wildcard);
    }

    @Test
    void tagFollowingRuleRequiresAuthentication() throws IOException {
        String source = Files.readString(SECURITY_CONFIG);
        int following = source.indexOf(FOLLOWING_MATCHER);

        String line = lineOf(source, following);

        assertThat(line).contains("HttpMethod.GET").contains("authenticated()");
        assertThat(line).doesNotContain("permitAll");
    }

    /** 取包含指定下标的整行（从行首到行尾） */
    private static String lineOf(String source, int index) {
        int start = source.lastIndexOf('\n', index) + 1;
        int end = source.indexOf('\n', index);
        return source.substring(start, end < 0 ? source.length() : end);
    }
}

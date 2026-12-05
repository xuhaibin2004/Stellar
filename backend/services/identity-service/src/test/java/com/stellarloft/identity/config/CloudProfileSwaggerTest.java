package com.stellarloft.identity.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code cloud} / 生产 Profile 的配置门禁：
 * <ol>
 *   <li>必须关闭 Swagger / OpenAPI（与 {@code SecurityConfig} 的 apiDocsEnabled 形成双保险）；</li>
 *   <li>不得内置测试机公网 IP、默认数据库账号或关闭 TLS 的连接参数——连接信息只能由部署环境注入。</li>
 * </ol>
 */
class CloudProfileSwaggerTest {

    private static final ClassPathResource CLOUD_YAML = new ClassPathResource("application-cloud.yml");

    @Test
    void cloudProfileDisablesOpenApi() throws IOException {
        List<PropertySource<?>> sources =
                new YamlPropertySourceLoader().load("application-cloud", CLOUD_YAML);
        assertThat(sources).isNotEmpty();
        PropertySource<?> yaml = sources.get(0);

        assertThat(yaml.getProperty("springdoc.api-docs.enabled")).isEqualTo(Boolean.FALSE);
        assertThat(yaml.getProperty("springdoc.swagger-ui.enabled")).isEqualTo(Boolean.FALSE);
    }

    @Test
    void cloudProfileHasNoHardcodedInfrastructure() throws IOException {
        String raw = CLOUD_YAML.getContentAsString(StandardCharsets.UTF_8);

        assertThat(raw).doesNotContain("175.24.132.52");
        assertThat(raw).doesNotContain("username: root");
        assertThat(raw).doesNotContain("useSSL=false");
        // 连接串必须来自本服务独占的变量，且不许回落到共享的 STELLAR_DB_URL——
        // 那种回退在启动期完全静默，会把 5 个服务又指回同一个库，垂直拆分等于白做
        assertThat(raw).contains("url: ${STELLAR_IDENTITY_DB_URL}");
        assertThat(raw).doesNotContain("${STELLAR_DB_URL}");
        assertThat(raw).contains("jdbc-url: ${STELLAR_IDENTITY_DB_READ_URL:${STELLAR_IDENTITY_DB_URL}}");
    }
}

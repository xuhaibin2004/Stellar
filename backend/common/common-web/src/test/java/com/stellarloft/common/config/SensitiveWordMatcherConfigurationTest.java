package com.stellarloft.common.config;

import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class SensitiveWordMatcherConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(SensitiveWordMatcherConfiguration.class);

    @Test
    @DisplayName("配置项按逗号装载为 Bean：trim / 去空 / 去重后匹配")
    void bindsConfiguredWords() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcherConfiguration()
                .sensitiveWordMatcher(" 广告, 违规 ,广告, ");

        assertThat(matcher.wordCount()).isEqualTo(2);
        assertThat(matcher.contains("这是一条广告")).isTrue();
        assertThat(matcher.contains("正常内容")).isFalse();
    }

    @Test
    @DisplayName("空配置装载为 0 个词条的 Bean，匹配恒为 false")
    void emptyConfigYieldsPassThroughMatcher() {
        SensitiveWordMatcher matcher = new SensitiveWordMatcherConfiguration().sensitiveWordMatcher("");

        assertThat(matcher.wordCount()).isZero();
        assertThat(matcher.contains("任意内容")).isFalse();
    }

    @Test
    @DisplayName("容器按 stellar.moderation.sensitive-words 注册唯一 Bean；未配置时注册 0 词放行 Bean")
    void registersBeanFromProperty() {
        runner.withPropertyValues("stellar.moderation.sensitive-words=广告,违规")
                .run(context -> {
                    assertThat(context).hasSingleBean(SensitiveWordMatcher.class);
                    assertThat(context.getBean(SensitiveWordMatcher.class).wordCount()).isEqualTo(2);
                    assertThat(context.getBean(SensitiveWordMatcher.class).contains("含违禁词的正文")).isFalse();
                    assertThat(context.getBean(SensitiveWordMatcher.class).contains("含违规的正文")).isTrue();
                });

        runner.run(context -> {
            assertThat(context).hasSingleBean(SensitiveWordMatcher.class);
            assertThat(context.getBean(SensitiveWordMatcher.class).wordCount()).isZero();
        });
    }
}

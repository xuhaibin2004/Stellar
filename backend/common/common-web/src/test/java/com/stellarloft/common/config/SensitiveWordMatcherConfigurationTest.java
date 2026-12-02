package com.stellarloft.common.config;

import com.stellarloft.common.lexicon.NoopSensitiveWordSyncPublisher;
import com.stellarloft.common.lexicon.SensitiveLexiconConfiguration;
import com.stellarloft.common.lexicon.SensitiveLexiconProperties;
import com.stellarloft.common.lexicon.SensitiveWordSyncCoordinator;
import com.stellarloft.common.lexicon.SensitiveWordSyncPublisher;
import com.stellarloft.common.sensitive.SensitiveWordMatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import static org.assertj.core.api.Assertions.assertThat;

class SensitiveWordMatcherConfigurationTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(SensitiveWordMatcherConfiguration.class);

    /** 阶段二的热更新引擎与本类同处一个上下文，用来守「无 Supplier 时行为与现网一致」 */
    private final ApplicationContextRunner lexiconRunner = new ApplicationContextRunner()
            .withUserConfiguration(SensitiveWordMatcherConfiguration.class, SensitiveLexiconConfiguration.class);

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

    @Test
    @DisplayName("未注册快照拉取实现时动态引擎全程惰性：无 RPC、无订阅容器、匹配行为不变")
    void dynamicEngineStaysInertWithoutSupplier() {
        lexiconRunner.withPropertyValues("stellar.moderation.sensitive-words=广告,违规").run(context -> {
            assertThat(context).hasNotFailed();
            SensitiveWordMatcher matcher = context.getBean(SensitiveWordMatcher.class);
            SensitiveWordSyncCoordinator coordinator = context.getBean(SensitiveWordSyncCoordinator.class);

            assertThat(coordinator.hasSupplier()).isFalse();
            assertThat(coordinator.syncNow("poll")).isFalse();
            assertThat(matcher.dynamicVersion()).isZero();
            assertThat(matcher.wordCount()).isEqualTo(2);
            assertThat(matcher.contains("含违规的正文")).isTrue();

            // Redis 未开启 → Noop 发布器；且绝不出现裸的监听容器 Bean
            assertThat(context.getBean(SensitiveWordSyncPublisher.class))
                    .isInstanceOf(NoopSensitiveWordSyncPublisher.class);
            assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
        });
    }

    @Test
    @DisplayName("sensitive-words 标量与 sensitive-lexicon.* 子键共存不报 BindException")
    void scalarWordsAndLexiconSubKeysCoexist() {
        lexiconRunner.withPropertyValues(
                "stellar.moderation.sensitive-words=广告,违规",
                "stellar.moderation.sensitive-lexicon.sync-interval-ms=1234",
                "stellar.moderation.sensitive-lexicon.max-jitter-ms=50").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(SensitiveWordMatcher.class).wordCount()).isEqualTo(2);
            SensitiveLexiconProperties properties = context.getBean(SensitiveLexiconProperties.class);
            assertThat(properties.getSyncIntervalMs()).isEqualTo(1234L);
            assertThat(properties.getMaxJitterMs()).isEqualTo(50L);
        });
    }
}
